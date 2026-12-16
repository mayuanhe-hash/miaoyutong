"""Pure-python prototype of the acoustic analyzer / rule engine / meow synth.
This mirrors the Kotlin implementation that ships in the Android app, so that
thresholds can be tuned and verified without an Android toolchain.
"""
import math, struct, wave, random

TARGET_SR = 16000
FRAME = 512
HOP = 160
ENV_HOP = 80
F0_MIN = 180.0
F0_MAX = 1600.0


# ----------------------------------------------------------------------------
# WAV helpers (mirror of WavIO.kt)
# ----------------------------------------------------------------------------
def read_wav(path):
    with wave.open(path, 'rb') as w:
        ch, sw, sr, n = w.getnchannels(), w.getsampwidth(), w.getframerate(), w.getnframes()
        raw = w.readframes(n)
    out = []
    if sw == 2:
        vals = struct.unpack('<%dh' % (len(raw) // 2), raw)
        for i in range(0, len(vals) - ch + 1, ch):
            out.append(sum(vals[i:i + ch]) / (ch * 32768.0))
    elif sw == 1:
        for i in range(0, len(raw) - ch + 1, ch):
            out.append(sum(raw[i:i + ch]) / (ch * 128.0) - 1.0)
    else:
        raise ValueError('unsupported sample width %d' % sw)
    return out, sr


def write_wav(path, samples, sr):
    with wave.open(path, 'wb') as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(sr)
        w.writeframes(b''.join(struct.pack('<h', max(-32767, min(32767, int(s * 32767)))) for s in samples))


def resample(samples, sr_in, sr_out):
    if sr_in == sr_out or not samples:
        return list(samples)
    n_out = int(round(len(samples) * sr_out / sr_in))
    ratio = sr_in / sr_out
    out = [0.0] * n_out
    for i in range(n_out):
        pos = i * ratio
        i0 = int(pos)
        frac = pos - i0
        a = samples[i0] if i0 < len(samples) else 0.0
        b = samples[i0 + 1] if i0 + 1 < len(samples) else a
        out[i] = a + (b - a) * frac
    return out


# ----------------------------------------------------------------------------
# FFT (mirror of Fft.kt)
# ----------------------------------------------------------------------------
_TW = {}
def _twiddles(n):
    if n not in _TW:
        _TW[n] = [complex(math.cos(-2 * math.pi * k / n), math.sin(-2 * math.pi * k / n)) for k in range(n // 2)]
    return _TW[n]


def fft(re, im):
    n = len(re)
    j = 0
    for i in range(1, n):
        bit = n >> 1
        while j & bit:
            j ^= bit
            bit >>= 1
        j |= bit
        if i < j:
            re[i], re[j] = re[j], re[i]
            im[i], im[j] = im[j], im[i]
    length = 2
    while length <= n:
        half = length // 2
        tw = _twiddles(length)
        for i in range(0, n, length):
            for k in range(half):
                wr = tw[k].real
                wi = tw[k].imag
                ur, ui = re[i + k], im[i + k]
                vr = re[i + k + half] * wr - im[i + k + half] * wi
                vi = re[i + k + half] * wi + im[i + k + half] * wr
                re[i + k], im[i + k] = ur + vr, ui + vi
                re[i + k + half], im[i + k + half] = ur - vr, ui - vi
        length <<= 1


def fft_mag(x):
    n = len(x)
    re = list(x)
    im = [0.0] * n
    fft(re, im)
    return [math.hypot(re[k], im[k]) for k in range(n // 2 + 1)]


# ----------------------------------------------------------------------------
# YIN pitch (mirror of AcousticAnalyzer.yin)
# ----------------------------------------------------------------------------
def yin_pitch(x, start, sr, f0_min=F0_MIN, f0_max=F0_MAX):
    tau_min = max(2, int(sr / f0_max))
    tau_max = int(sr / f0_min)
    w = 512
    if start + w + tau_max >= len(x):
        return (0.0, 0.0)
    frame = x[start:start + w]
    n = w
    d = [0.0] * (tau_max + 1)
    for tau in range(1, tau_max + 1):
        s = 0.0
        for i in range(tau, n):
            diff = frame[i] - frame[i - tau]
            s += diff * diff
        d[tau] = s
    cmnd = [0.0] * (tau_max + 1)
    run = 0.0
    cmnd[0] = 1.0
    for tau in range(1, tau_max + 1):
        run += d[tau]
        cmnd[tau] = d[tau] * tau / run if run > 1e-12 else 1.0
    tau_est = -1
    for tau in range(tau_min, tau_max):
        if cmnd[tau] < 0.32:
            while tau + 1 < tau_max and cmnd[tau + 1] < cmnd[tau]:
                tau += 1
            tau_est = tau
            break
    if tau_est < 0:
        best = tau_min
        for tau in range(tau_min, tau_max + 1):
            if cmnd[tau] < cmnd[best]:
                best = tau
        if cmnd[best] > 0.78:
            return (0.0, max(0.0, 1.0 - cmnd[best]))
        tau_est = best
    # parabolic interpolation
    if 1 <= tau_est < tau_max:
        a, b, c = cmnd[tau_est - 1], cmnd[tau_est], cmnd[tau_est + 1]
        denom = a - 2 * b + c
        shift = 0.5 * (a - c) / denom if abs(denom) > 1e-9 else 0.0
        shift = max(-1.0, min(1.0, shift))
    else:
        shift = 0.0
    f0 = sr / (tau_est + shift)
    harm = max(0.0, min(1.0, 1.0 - cmnd[tau_est]))
    return (f0, harm)


# ----------------------------------------------------------------------------
# Analyzer (mirror of AcousticAnalyzer.kt)
# ----------------------------------------------------------------------------
def _percentile(vals, p):
    if not vals:
        return 0.0
    s = sorted(vals)
    k = (len(s) - 1) * p / 100.0
    lo = int(math.floor(k))
    hi = int(math.ceil(k))
    if lo == hi:
        return s[lo]
    return s[lo] + (s[hi] - s[lo]) * (k - lo)


def _db(v):
    return 20.0 * math.log10(v + 1e-9)


def _hz_db(lin):
    return max(-90.0, min(0.0, _db(lin)))


def analyze(pcm, sr=TARGET_SR, debug=False):
    x = resample(pcm, sr, TARGET_SR)
    sr = TARGET_SR
    n = len(x)
    # DC removal
    mean = sum(x) / max(1, n)
    x = [v - mean for v in x]
    # 1-pole high pass at 60 Hz
    a = math.exp(-2 * math.pi * 60.0 / sr)
    prev_in = 0.0
    prev_out = 0.0
    hp = [0.0] * n
    for i in range(n):
        y = a * (prev_out + x[i] - prev_in)
        hp[i] = y
        prev_in = x[i]
        prev_out = y
    x = hp
    peak = max((abs(v) for v in x), default=0.0)
    if peak > 1e-6:
        g = 0.9 / peak
        x = [v * g for v in x]

    # ---- per-frame (10 ms hop) features ----
    n_frames = max(0, (n - FRAME) // HOP + 1)
    win = [0.5 - 0.5 * math.cos(2 * math.pi * i / (FRAME - 1)) for i in range(FRAME)]
    frames = []
    for fi in range(n_frames):
        st = fi * HOP
        seg = x[st:st + FRAME]
        rms = math.sqrt(sum(v * v for v in seg) / FRAME)
        rms_db = _hz_db(rms)
        wseg = [seg[i] * win[i] for i in range(FRAME)]
        mag = fft_mag(wseg)
        # power spectrum bins 1..255
        b_lo = int(round(150.0 * FRAME / sr))  # skip near-DC rumble
        tot_p = 0.0
        cen_num = 0.0
        log_sum = 0.0
        cnt = 0
        low = mid = high = 0.0
        for k in range(b_lo, FRAME // 2):
            p = mag[k] * mag[k] + 1e-12
            f = k * sr / FRAME
            tot_p += p
            cen_num += f * p
            log_sum += math.log(p)
            cnt += 1
            if f < 600:
                low += p
            elif f < 2500:
                mid += p
            else:
                high += p
        centroid = cen_num / tot_p if tot_p > 0 else 0.0
        flatness = math.exp(log_sum / cnt) / ((tot_p / cnt) + 1e-12) if cnt else 0.0
        flatness = max(0.0, min(1.0, flatness))
        # rolloff 85%
        acc = 0.0
        rolloff = 0.0
        for k in range(b_lo, FRAME // 2):
            acc += mag[k] * mag[k]
            if acc >= 0.85 * tot_p:
                rolloff = k * sr / FRAME
                break
        # ZCR
        zc = 0
        for i in range(1, FRAME):
            if (seg[i - 1] < 0) != (seg[i] < 0):
                zc += 1
        zcr = zc / (FRAME / sr) / 2.0
        f0, harm = yin_pitch(x, st, sr)
        voiced = f0 > 0 and rms_db > -55.0 and harm >= 0.35
        frames.append({
            't': fi * HOP / sr, 'rms_db': rms_db, 'centroid': centroid, 'flatness': flatness,
            'rolloff': rolloff, 'zcr': zcr, 'f0': f0 if voiced else 0.0, 'harm': harm if voiced else 0.0,
            'low': low / (tot_p + 1e-12), 'mid': mid / (tot_p + 1e-12), 'high': high / (tot_p + 1e-12),
        })

    # ---- envelope @ 200 Hz ----
    env = []
    for st in range(0, max(1, n - ENV_HOP + 1), ENV_HOP):
        seg = x[st:st + ENV_HOP]
        env.append(math.sqrt(sum(v * v for v in seg) / ENV_HOP))

    if not frames:
        return {'error': 'too_short'}

    e_list = [f['rms_db'] for f in frames]
    peak_db = max(e_list)
    noise_floor = _percentile(e_list, 15)
    thr = max(peak_db - 26.0, -52.0)
    if peak_db - noise_floor > 12.0:
        thr = max(thr, noise_floor + 9.0)
    active = [f['rms_db'] > thr for f in frames]

    # segments with gap merge (<= 60 ms) & min length 50 ms
    segs = []
    i = 0
    while i < n_frames:
        if not active[i]:
            i += 1
            continue
        j = i
        while j + 1 < n_frames:
            if active[j + 1]:
                j += 1
                continue
            gap = 0
            k = j + 1
            while k < n_frames and not active[k]:
                gap += 1
                k += 1
            if gap <= 6 and k < n_frames:
                j = k
            else:
                break
        if (j - i + 1) >= 5:
            segs.append((i, j + 1))
        i = j + 1

    def analyze_seg(a, b):
        fl = frames[a:b]
        dur = (b - a) * HOP / sr
        act = [f for f in fl if f['rms_db'] > thr]
        voiced = [f for f in fl if f['f0'] > 0]
        mean_db = sum(f['rms_db'] for f in act) / max(1, len(act))
        seg_peak = max(f['rms_db'] for f in fl)
        # attack: time from first active frame above peak-20 to peak
        att = 0.0
        pi = max(range(len(fl)), key=lambda idx: fl[idx]['rms_db'])
        ai = pi
        while ai > 0 and fl[ai - 1]['rms_db'] > seg_peak - 20.0:
            ai -= 1
        if len(voiced) >= 2:
            att = (pi - ai) * HOP / sr * 1000.0
        else:
            att = (pi - ai) * HOP / sr * 1000.0
        f0_vals = [f['f0'] for f in voiced]
        if len(f0_vals) >= 3:
            nv = len(f0_vals)
            f0_med = _percentile(f0_vals, 50)
            k = max(1, nv // 5)
            first = sum(f0_vals[:k]) / k
            last = sum(f0_vals[-k:]) / k
            f0_max = max(f0_vals)
            f0_min = min(f0_vals)
            rise = 12.0 * math.log2(max(1e-3, f0_max) / max(1e-3, first))
            fall = 12.0 * math.log2(max(1e-3, f0_max) / max(1e-3, last))
            peak_pos = f0_vals.index(f0_max) / float(max(1, nv - 1))
            # linear regression slope in semitones / second
            ys = [12.0 * math.log2(max(1e-3, v)) for v in f0_vals]
            mx = (nv - 1) / 2.0 * HOP / sr
            my = sum(ys) / nv
            num = den = 0.0
            for i in range(nv):
                dx = i * HOP / sr - mx
                num += dx * (ys[i] - my)
                den += dx * dx
            slope = num / den if den > 1e-9 else 0.0
            f0_range = 12.0 * math.log2(max(1e-3, _percentile(f0_vals, 90)) / max(1e-3, _percentile(f0_vals, 10)))
            m = f0_med
            sd = math.sqrt(sum((v - m) ** 2 for v in f0_vals) / nv)
            f0_std_semi = 12.0 * math.log2(max(1e-3, m + sd) / max(1e-3, m))
            voiced_ratio = len(voiced) / len(fl)
        else:
            f0_med = 0.0
            slope = 0.0
            f0_range = 0.0
            f0_std_semi = 0.0
            rise = 0.0
            fall = 0.0
            peak_pos = 0.5
            voiced_ratio = len(voiced) / len(fl)
        cent = sum(f['centroid'] for f in act) / max(1, len(act))
        flat = sum(f['flatness'] for f in act) / max(1, len(act))
        harm = sum(f['harm'] for f in voiced) / len(voiced) if voiced else 0.0
        zcr = sum(f['zcr'] for f in act) / max(1, len(act))
        high = sum(f['high'] for f in act) / max(1, len(act))
        # envelope modulation 20-38 Hz on this segment (linear env)
        ea = max(0, (a * HOP) // ENV_HOP)
        eb = min(len(env), ((b * HOP) // ENV_HOP) + 1)
        mod = 0.0
        if eb - ea >= 16:
            e = env[ea:eb]
            em = sum(e) / len(e)
            e = [v - em for v in e]
            var = sum(v * v for v in e) / len(e)
            if var > 1e-10:
                sr_env = sr / ENV_HOP
                best = 0.0
                for fhz in range(20, 39, 2):
                    w = 2 * math.pi * fhz / sr_env
                    re_ = sum(e[i] * math.cos(w * i) for i in range(len(e)))
                    im_ = sum(e[i] * math.sin(w * i) for i in range(len(e)))
                    p = (re_ * re_ + im_ * im_) * 2.0 / (len(e) * len(e))
                    best = max(best, p / var)
                mod = min(1.2, best * 2.0)
        noise_like = 1.0 if (flat > 0.30 and (not voiced or harm < 0.35)) else 0.0
        return {
            'dur': dur, 'mean_db': mean_db, 'peak_db': seg_peak, 'attack_ms': att,
            'f0': f0_med, 'slope': slope, 'f0_range': f0_range, 'f0_std': f0_std_semi,
            'rise': rise, 'fall': fall, 'peak_pos': peak_pos,
            'centroid': cent, 'flatness': flat, 'harm': harm, 'zcr': zcr, 'high': high,
            'mod': mod, 'voiced_ratio': voiced_ratio, 'noise_like': noise_like,
        }

    seg_feats = [analyze_seg(a, b) for a, b in segs]
    voiced_segs = [s for s in seg_feats if s['f0'] > 0]
    tot_span = (segs[-1][1] - segs[0][0]) * HOP / sr if segs else 0.0
    agg = {
        'n_segs': len(seg_feats),
        'voiced_segs': len(voiced_segs),
        'total_dur': sum(s['dur'] for s in seg_feats),
        'span': tot_span,
        'n_noise': sum(1 for s in seg_feats if s['noise_like'] > 0.5),
    }
    if seg_feats:
        # aggregate pitch over voiced segments (median)
        f0s = [s['f0'] for s in voiced_segs]
        agg['f0'] = _percentile(f0s, 50) if f0s else 0.0
        agg['dur'] = sum(s['dur'] for s in seg_feats) / len(seg_feats)
        agg['mean_db'] = sum(s['mean_db'] for s in seg_feats) / len(seg_feats)
        agg['peak_db'] = max(s['peak_db'] for s in seg_feats)
        agg['attack_ms'] = _percentile([s['attack_ms'] for s in seg_feats], 50)
        agg['slope'] = sum(s['slope'] for s in voiced_segs) / len(voiced_segs) if voiced_segs else 0.0
        agg['f0_range'] = sum(s['f0_range'] for s in voiced_segs) / len(voiced_segs) if voiced_segs else 0.0
        agg['f0_std'] = sum(s['f0_std'] for s in voiced_segs) / len(voiced_segs) if voiced_segs else 0.0
        agg['rise'] = sum(s['rise'] for s in voiced_segs) / len(voiced_segs) if voiced_segs else 0.0
        agg['fall'] = sum(s['fall'] for s in voiced_segs) / len(voiced_segs) if voiced_segs else 0.0
        agg['peak_pos'] = sum(s['peak_pos'] for s in voiced_segs) / len(voiced_segs) if voiced_segs else 0.5
        agg['centroid'] = sum(s['centroid'] for s in seg_feats) / len(seg_feats)
        agg['flatness'] = sum(s['flatness'] for s in seg_feats) / len(seg_feats)
        agg['harm'] = sum(s['harm'] for s in voiced_segs) / len(voiced_segs) if voiced_segs else 0.0
        agg['zcr'] = sum(s['zcr'] for s in seg_feats) / len(seg_feats)
        agg['high'] = sum(s['high'] for s in seg_feats) / len(seg_feats)
        agg['mod'] = max(s['mod'] for s in seg_feats)
        agg['rate'] = len(seg_feats) / tot_span if tot_span > 0.05 else 0.0
    res = {'agg': agg, 'segs': seg_feats, 'peak_db': peak_db, 'noise_floor': noise_floor, 'thr': thr}
    if debug:
        res['frames'] = frames
        res['raw'] = x
    return res


# ----------------------------------------------------------------------------
# Synth (mirror of CatSynth.kt) - filled in below
# ----------------------------------------------------------------------------
class Reson:
    """Klatt-style 2-pole resonator, unconditionally stable for r < 1."""
    def __init__(self, sr):
        self.sr = sr
        self.y1 = 0.0
        self.y2 = 0.0
        self.a = 1.0
        self.b = 0.0
        self.c = 0.0

    def set(self, f, bw):
        r = math.exp(-math.pi * max(20.0, bw) / self.sr)
        self.b = 2.0 * r * math.cos(2.0 * math.pi * min(f, self.sr * 0.45) / self.sr)
        self.c = -r * r
        self.a = 1.0 - self.b - self.c

    def process(self, x):
        y = self.a * x + self.b * self.y1 + self.c * self.y2
        self.y2 = self.y1
        self.y1 = y
        return y


VOWELS = {
    # formants (F1,F2,F3) Hz and bandwidth-ish Q values
    'm': ((280.0, 1100.0, 2300.0), (4.0, 5.0, 6.0)),
    'e': ((560.0, 2100.0, 2900.0), (5.0, 6.0, 7.0)),
    'a': ((980.0, 1750.0, 2900.0), (5.0, 6.0, 7.0)),
    'o': ((650.0, 1150.0, 2700.0), (5.0, 6.0, 7.0)),
    'u': ((430.0, 950.0, 2500.0), (4.5, 5.5, 6.5)),
    'i': ((380.0, 2500.0, 3200.0), (4.0, 6.0, 7.0)),
}

PRESETS = {
    # name: params for synthesize()
    'food':      dict(n=3, f0=520, dur=0.42, gap=0.17, contour=(0.84, 1.08, 1.26, 1.02), formants=('m', 'e', 'a', 'o'), energy=0.78, breath=0.06, vibrato=(0, 0), trill=0, sharp=0.35),
    'happy':     dict(n=2, f0=600, dur=0.30, gap=0.14, contour=(0.95, 1.30, 1.10, 0.80), formants=('m', 'e', 'i', 'a'), energy=0.72, breath=0.05, vibrato=(0, 0), trill=0, sharp=0.3),
    'attention': dict(n=1, f0=500, dur=0.72, gap=0.2, contour=(0.88, 1.02, 1.08, 0.86), formants=('m', 'e', 'a', 'o'), energy=0.50, breath=0.09, vibrato=(0, 0), trill=0, sharp=0.25),
    'play':      dict(n=3, f0=680, dur=0.20, gap=0.10, contour=(0.92, 1.26, 1.12, 0.86), formants=('m', 'e', 'i', 'e'), energy=0.74, breath=0.05, vibrato=(0, 0), trill=0, sharp=0.3),
    'affection': dict(n=1, f0=380, dur=0.62, gap=0.2, contour=(0.95, 1.08, 1.02, 0.90), formants=('m', 'e', 'e', 'o'), energy=0.52, breath=0.07, vibrato=(0, 0), trill=0.55, sharp=0.5),
    'relaxed':   dict(n=1, f0=26, dur=1.6, gap=0.0, contour=(1.0, 1.0, 1.0, 1.0), formants=None, energy=0.5, breath=0.0, vibrato=(0, 0), trill=0, sharp=0, purr=True),
    'lonely':    dict(n=2, f0=430, dur=1.05, gap=0.35, contour=(0.80, 1.24, 1.06, 0.62), formants=('m', 'e', 'a', 'o'), energy=0.68, breath=0.08, vibrato=(0, 0), trill=0, sharp=0.25),
    'angry':     dict(n=1, f0=265, dur=0.78, gap=0.2, contour=(1.06, 1.06, 0.98, 0.86), formants=('m', 'a', 'a', 'o'), energy=0.86, breath=0.22, vibrato=(0, 0), trill=0, sharp=0.6, rough=0.95),
    'warning':   dict(n=1, f0=150, dur=0.6, gap=0.2, contour=(1.0, 1.05, 1.0, 0.9), formants=None, energy=0.8, breath=0.0, vibrato=(0, 0), trill=0, sharp=0, hiss=True),
    'pain':      dict(n=1, f0=980, dur=0.76, gap=0.2, contour=(1.10, 1.26, 1.08, 0.72), formants=('m', 'e', 'i', 'e'), energy=0.86, breath=0.18, vibrato=(0, 0), trill=0, sharp=0.12, rough=0.75),
    'mating':    dict(n=2, f0=390, dur=1.15, gap=0.3, contour=(0.88, 1.16, 1.10, 0.78), formants=('m', 'e', 'a', 'o'), energy=0.72, breath=0.08, vibrato=(5.5, 0.07), trill=0, sharp=0.3),
    'gentle':    dict(n=1, f0=360, dur=0.55, gap=0.2, contour=(0.92, 1.04, 1.0, 0.88), formants=('m', 'e', 'e', 'o'), energy=0.45, breath=0.08, vibrato=(0, 0), trill=0.35, sharp=0.5),
}


def _contour_val(kp, u):
    # piecewise linear through 4 key points at u = 0, .3, .65, 1
    xs = (0.0, 0.30, 0.65, 1.0)
    if u <= 0:
        return kp[0]
    if u >= 1:
        return kp[3]
    for i in range(3):
        if u <= xs[i + 1]:
            t = (u - xs[i]) / (xs[i + 1] - xs[i])
            return kp[i] + (kp[i + 1] - kp[i]) * t
    return kp[3]


def _vowel_at(formants, u):
    # morph through 4 vowels across [0, .3, .65, 1]
    xs = (0.0, 0.30, 0.65, 1.0)
    if u <= 0:
        a = b = formants[0]; t = 0.0
    elif u >= 1:
        a = b = formants[3]; t = 0.0
    else:
        for i in range(3):
            if u <= xs[i + 1]:
                a, b = formants[i], formants[i + 1]
                t = (u - xs[i]) / (xs[i + 1] - xs[i])
                break
    fa, qa = VOWELS[a]
    fb, qb = VOWELS[b]
    return ([fa[j] + (fb[j] - fa[j]) * t for j in range(3)], [qa[j] + (qb[j] - qa[j]) * t for j in range(3)])


def _synth_meow(p, sr=22050, seed=7):
    rnd = random.Random(seed)
    n = max(1, int(p['n']))
    dur = p['dur']
    gap = p['gap']
    total = n * dur + (n - 1) * gap
    out = [0.0] * int((total + 0.08) * sr)
    energy = p.get('energy', 0.7)
    breath = p.get('breath', 0.06)
    base_f0 = p.get('f0', 500.0)
    cont = p.get('contour', (0.9, 1.2, 1.05, 0.75))
    sharp = p.get('sharp', 0.3)
    trill_depth = p.get('trill', 0.0)
    vib_rate, vib_depth = p.get('vibrato', (0, 0))
    rough = p.get('rough', 0.0)
    for s in range(n):
        off = s * (dur + gap) + 0.03
        start = int(off * sr)
        L = int(dur * sr)
        # slight variation per syllable
        f0_mul = 1.0 + rnd.uniform(-0.03, 0.03)
        phase = 0.0
        r1 = Reson(sr); r2 = Reson(sr); r3 = Reson(sr); r4 = Reson(sr)
        lowpass = 0.0
        blk = 64
        for i in range(L):
            u = i / float(L)
            if i % blk == 0:
                fm, qm = _vowel_at(p['formants'], u)
                r1.set(fm[0], 80.0 + 25.0 * qm[0])
                r2.set(fm[1], 100.0 + 25.0 * qm[1])
                r3.set(fm[2], 160.0 + 30.0 * qm[2])
                r4.set(3600.0 + 0.22 * fm[1], 320.0)
            # pitch contour
            c = _contour_val(cont, u)
            if vib_depth > 0:
                c *= 1.0 + vib_depth * math.sin(2 * math.pi * vib_rate * u * dur)
            if rough > 0:
                c *= 1.0 + rough * 0.08 * math.sin(2 * math.pi * 31.0 * u * dur) + rough * 0.05 * (rnd.random() - 0.5)
            f0 = base_f0 * c * f0_mul
            # harmonics
            src = 0.0
            kmax = min(24, int(sr * 0.45 / f0))
            for k in range(1, kmax + 1):
                src += math.sin(k * phase) / (k ** 1.15)
            phase += 2 * math.pi * f0 / sr
            # trill: 28 Hz amplitude modulation
            am = 1.0
            if trill_depth > 0:
                am = 1.0 - trill_depth * (0.5 + 0.5 * math.sin(2 * math.pi * 28.0 * u * dur - math.pi / 2))
            src *= am
            # envelope
            att = max(0.012, 0.05 * sharp + 0.004)
            rel = max(0.03, 0.20 - 0.10 * sharp)
            if u * dur < att:
                env = (u * dur) / att
            elif u > 1.0 - rel / dur:
                env = max(0.0, (1.0 - u) * dur / rel)
            else:
                env = 1.0
            env *= (1.0 - 0.25 * u)  # gentle natural decay
            # breath noise
            noise = (rnd.random() * 2 - 1) * breath
            v = src + noise
            # nasal onset lowpass for 'm'
            if u < 0.12:
                lowpass += 0.12 * (v - lowpass)
                v = lowpass * 1.6 + v * 0.45
            y = r1.process(v)
            y = r2.process(y)
            y = r3.process(y)
            y = r4.process(y) * 3.2
            y *= env * energy * 1.4
            if start + i < len(out):
                out[start + i] += y
    # normalize & soft clip
    pk = max((abs(v) for v in out), default=0.0)
    g = 1.0 / pk if pk > 1e-6 else 1.0
    target = 0.34 * energy
    out = [math.tanh(v * g * 1.15) * target for v in out]
    # fade edges
    f = int(0.005 * sr)
    for i in range(min(f, len(out))):
        out[i] *= i / f
        out[-1 - i] *= i / f
    return out


def _synth_hiss(p, sr=22050, seed=11):
    rnd = random.Random(seed)
    dur = p['dur']
    L = int(dur * sr)
    out = [0.0] * (L + int(0.05 * sr))
    bp1 = Reson(sr); bp2 = Reson(sr)
    lp = 0.0
    for i in range(L):
        u = i / float(L)
        if i % 64 == 0:
            bp1.set(2900.0 + 900.0 * u, 1900.0)
            bp2.set(5200.0 + 500.0 * u, 2200.0)
        noise = rnd.random() * 2 - 1
        v = bp1.process(noise) + bp2.process(noise) * 0.8
        # growl rumble
        lp += 0.06 * (noise - lp)
        v += lp * 0.9 * math.sin(2 * math.pi * 110.0 * i / sr)
        env = min(1.0, i / (0.03 * sr)) * min(1.0, (L - i) / (0.06 * sr)) * (1.0 - 0.35 * u)
        out[i] = v * env * p.get('energy', 0.8) * 2.2
    pk = max((abs(v) for v in out), default=0.0)
    g = 1.0 / pk if pk > 1e-6 else 1.0
    target = 0.34 * p.get('energy', 0.8)
    return [math.tanh(v * g * 1.15) * target for v in out]


def _synth_purr(p, sr=22050, seed=13):
    rnd = random.Random(seed)
    dur = p['dur']
    L = int(dur * sr)
    out = [0.0] * (L + int(0.05 * sr))
    bp = Reson(sr); bp2 = Reson(sr)
    lp = 0.0
    for i in range(L):
        u = i / float(L)
        if i % 64 == 0:
            bp.set(240.0, 140.0)
            bp2.set(560.0, 200.0)
        # pulsatile glottal-like source at ~26 Hz + noise
        ph = (u * dur * 26.0) % 1.0
        pulse = max(0.0, math.sin(2 * math.pi * ph)) ** 2
        noise = rnd.random() * 2 - 1
        v = (pulse * 0.9 + noise * 0.25)
        lp += 0.05 * (v - lp)
        y = bp.process(v) * 1.0 + bp2.process(v) * 0.6 + lp * 0.5
        env = min(1.0, i / (0.12 * sr)) * min(1.0, (L - i) / (0.25 * sr))
        out[i] = y * env * p.get('energy', 0.5) * 3.0
    pk = max((abs(v) for v in out), default=0.0)
    g = 1.0 / pk if pk > 1e-6 else 1.0
    target = 0.34 * p.get('energy', 0.5)
    return [math.tanh(v * g) * target for v in out]


def synthesize(preset, sr=22050, seed=7):
    p = PRESETS[preset] if isinstance(preset, str) else preset
    if p.get('purr'):
        return _synth_purr(p, sr, seed)
    if p.get('hiss'):
        return _synth_hiss(p, sr, seed)
    return _synth_meow(p, sr, seed)


# ----------------------------------------------------------------------------
# Voice -> meow (mirror of VoiceMeowConverter.kt)
# ----------------------------------------------------------------------------
def extract_voice_contour(voice, sr=16000, hop=160):
    """Returns (f0_series_hz, amp_series_0_1, frame_ms) for the active region, or None."""
    n = len(voice)
    if n < sr // 4:
        return None
    fr = []
    n_frames = max(0, (n - 512) // hop + 1)
    for i in range(n_frames):
        st = i * hop
        seg = voice[st:st + 512]
        rms = math.sqrt(sum(v * v for v in seg) / 512.0)
        f0, harm = yin_pitch(voice, st, sr, 80.0, 600.0)
        fr.append((rms, f0 if harm >= 0.45 else 0.0))
    if not fr:
        return None
    mx = max(a for a, _ in fr)
    if mx < 1e-4:
        return None
    floor = max(mx * 10 ** (-25.0 / 20.0), 1e-4)
    act = [i for i, (a, _) in enumerate(fr) if a > floor]
    if len(act) < 12:
        return None
    a0, a1 = act[0], act[-1] + 1
    a1 = min(a1, a0 + 320)  # max ~3.2 s
    amps = [fr[i][0] for i in range(a0, a1)]
    f0s = [fr[i][1] for i in range(a0, a1)]
    pk = max(amps)
    env = [a / pk for a in amps]
    # smooth envelope (attack fast, release slower)
    sm = []
    cur = 0.0
    for e in env:
        coef = 0.35 if e > cur else 0.10
        cur += coef * (e - cur)
        sm.append(cur)
    mx2 = max(sm) if sm else 1.0
    sm = [max(0.05, v / mx2) for v in sm]
    # interpolate voiced f0, fallback to a default contour
    voiced = [i for i, f in enumerate(f0s) if f > 0]
    if len(voiced) >= 3:
        out_f0 = []
        for i in range(len(f0s)):
            if f0s[i] > 0:
                out_f0.append(f0s[i])
            else:
                prev = max([j for j in voiced if j < i], default=None)
                nxt = min([j for j in voiced if j > i], default=None)
                if prev is None and nxt is None:
                    out_f0.append(0.0)
                elif prev is None:
                    out_f0.append(f0s[nxt])
                elif nxt is None:
                    out_f0.append(f0s[prev])
                else:
                    w = (i - prev) / float(nxt - prev)
                    out_f0.append(f0s[prev] * (1 - w) + f0s[nxt] * w)
        med = sorted(f for f in out_f0 if f > 0)[len([f for f in out_f0 if f > 0]) // 2]
        ratio = 2.6 * (1.0 + 0.0)
        cat = [max(270.0, min(1250.0, f * ratio)) for f in out_f0 if f > 0]
        return cat, sm
    # fallback: energy-driven rise-fall contour
    L = len(sm)
    base = 430.0
    cat = []
    for i in range(L):
        u = i / float(max(1, L - 1))
        c = _contour_val((0.85, 1.10, 1.20, 0.74), u)
        cat.append(base * c)
    return cat, sm


def synthesize_contour(cat_f0, env, sr=22050, energy=0.75, breath=0.08, rough=0.06, seed=5, formants=('m', 'e', 'a', 'o')):
    """Contour-driven meow: f0/env arrays sampled at 10 ms (100 Hz)."""
    rnd = random.Random(seed)
    hop = 0.01
    L = int(len(cat_f0) * hop * sr)
    if L <= 0:
        return []
    r1 = Reson(sr); r2 = Reson(sr); r3 = Reson(sr); r4 = Reson(sr)
    phase = 0.0
    out = [0.0] * L
    f0 = cat_f0[0]; amp = env[0]
    for i in range(L):
        fi = (i / float(sr)) / hop
        idx = min(len(cat_f0) - 1, int(fi))
        idx2 = min(len(cat_f0) - 1, idx + 1)
        t = fi - idx
        f0 = cat_f0[idx] + (cat_f0[idx2] - cat_f0[idx]) * t
        amp = env[idx] + (env[idx2] - env[idx]) * t
        u = i / float(L)
        if i % 64 == 0:
            fm, qm = _vowel_at(formants, u)
            r1.set(fm[0], 80.0 + 25.0 * qm[0])
            r2.set(fm[1], 100.0 + 25.0 * qm[1])
            r3.set(fm[2], 160.0 + 30.0 * qm[2])
            r4.set(3600.0 + 0.22 * fm[1], 320.0)
        src = 0.0
        kmax = min(22, int(sr * 0.45 / f0))
        for k in range(1, kmax + 1):
            src += math.sin(k * phase) / (k ** 1.15)
        phase += 2 * math.pi * f0 / sr
        src *= 1.0 + rough * 0.10 * (rnd.random() - 0.5)
        v = src + (rnd.random() * 2 - 1) * breath
        y = r4.process(r3.process(r2.process(r1.process(v)))) * 3.2
        # fade edges
        edge = min(1.0, i / (0.008 * sr), (L - i) / (0.02 * sr))
        out[i] = y * amp * edge
    pk = max((abs(v) for v in out), default=0.0)
    g = 1.0 / pk if pk > 1e-6 else 1.0
    target = 0.34 * energy
    out = [math.tanh(v * g * 1.15) * target for v in out]
    f = int(0.005 * sr)
    for i in range(min(f, len(out))):
        out[i] *= i / f
        out[-1 - i] *= i / f
    return out


def voice_to_meow(voice, sr=16000):
    ex = extract_voice_contour(voice, sr)
    if ex is None:
        return None, None
    cat, env = ex
    return synthesize_contour(cat, env), (cat, env)


def make_fake_voice(f0_base=180.0, contour=(0.85, 1.05, 1.25, 0.9), dur=1.0, syllables=3, sr=16000, seed=3):
    """Formant-ish sawtooth 'voice' with pauses, used only for prototype tests."""
    rnd = random.Random(seed)
    L = int(dur * sr)
    out = [0.0] * L
    ph = 0.0
    r1 = Reson(sr); r2 = Reson(sr)
    for i in range(L):
        u = i / float(L)
        if i % 64 == 0:
            r1.set(700.0, 90.0)
            r2.set(1300.0, 110.0)
        # syllable gating (3 syllables with gaps)
        syl = (u * syllables) % 1.0
        gate = 1.0 if 0.12 < syl < 0.86 else 0.0
        c = _contour_val(contour, u)
        f = f0_base * c
        ph += 2 * math.pi * f / sr
        src = sum(math.sin(k * ph) / k for k in range(1, 12))
        v = (r1.process(src) + r2.process(src) * 0.6) * gate
        out[i] = v * gate * 0.2
    pk = max(abs(v) for v in out) or 1.0
    return [v / pk * 0.4 for v in out]


if __name__ == '__main__':
    import sys
    for name in ('B_BRA01_MC_MN_SIM01_301.wav', 'F_MIN01_EU_FN_BEN01_102.wav', 'I_MIN01_EU_FN_BEN01_106.wav'):
        x, sr = read_wav('samples/' + name)
        r = analyze(x, sr)
        print('===', name, 'sr=%d n=%d dur=%.2fs' % (sr, len(x), len(x) / sr))
        a = r['agg']
        print('agg:', {k: (round(v, 2) if isinstance(v, float) else v) for k, v in a.items()})
        for si, s in enumerate(r['segs']):
            print(' seg%d:' % si, {k: (round(v, 2) if isinstance(v, float) else v) for k, v in s.items()})
