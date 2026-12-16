import cat_dsp as c
import math

def yin(x, start, sr, thr=0.32, max_cm=0.78):
    # mirrors cat_dsp.yin_pitch (kept only for experimentation)
    tau_min = max(2, int(sr / c.F0_MAX)); tau_max = int(sr / c.F0_MIN)
    if start + 512 + tau_max >= len(x): return (0.0, 0.0)
    frame = x[start:start+512]
    d = [0.0] * (tau_max + 1)
    for tau in range(1, tau_max + 1):
        d[tau] = sum((frame[i] - frame[i - tau]) ** 2 for i in range(tau, 512))
    cm = [1.0] * (tau_max + 1); run = 0.0
    for tau in range(1, tau_max + 1):
        run += d[tau]; cm[tau] = d[tau] * tau / run if run > 1e-12 else 1.0
    est = -1
    for tau in range(tau_min, tau_max):
        if cm[tau] < thr:
            while tau + 1 < tau_max and cm[tau + 1] < cm[tau]: tau += 1
            est = tau; break
    if est < 0:
        best = min(range(tau_min, tau_max + 1), key=lambda t: cm[t])
        if cm[best] > max_cm: return (0.0, max(0.0, 1.0 - cm[best]))
        est = best
    if 1 <= est < tau_max:
        a, b, cc = cm[est - 1], cm[est], cm[est + 1]; den = a - 2 * b + cc
        sh = 0.5 * (a - cc) / den if abs(den) > 1e-9 else 0.0
    else:
        sh = 0.0; b = cm[est]
    return (sr / (est + max(-1, min(1, sh))), max(0.0, 1.0 - b))

c.yin_pitch = yin
if __name__ == '__main__':
    for name in ('B_BRA01_MC_MN_SIM01_301.wav', 'F_MIN01_EU_FN_BEN01_102.wav', 'I_MIN01_EU_FN_BEN01_106.wav'):
        x, sr = c.read_wav('samples/' + name)
        r = c.analyze(x, sr, debug=True)
        fr = r['frames']
        print('===', name, 'len', len(x), 'sr', sr)
        print(' db  :', [round(fr[i]['rms_db']) for i in range(0, len(fr), 8)])
        print(' f0  :', [round(fr[i]['f0']) for i in range(0, len(fr), 8)])
        print(' harm:', [round(fr[i]['harm'], 2) for i in range(0, len(fr), 8)])
        a = r['agg']
        keys = ('n_segs', 'voiced_segs', 'dur', 'f0', 'centroid', 'flatness', 'mod', 'slope', 'f0_range', 'f0_std', 'rate', 'peak_db', 'mean_db', 'attack_ms')
        print(' agg:', {k: (round(v, 2) if isinstance(v, float) else v) for k, v in a.items() if k in keys})
        for si, s in enumerate(r['segs']):
            print('  seg%d' % si, {k: (round(v, 2) if isinstance(v, float) else v) for k, v in s.items()})
