"""Rule-based intent classifier prototype (mirror of IntentClassifier.kt)."""
import math
from cat_dsp import PRESETS, synthesize, analyze, resample, read_wav

INTENT_IDS = ['hungry', 'attention', 'play', 'affection', 'relaxed', 'lonely', 'angry', 'warning', 'pain', 'mating']


def band(x, a, b, c, d):
    if x <= a or x >= d:
        return 0.0
    if b <= x <= c:
        return 1.0
    if x < b:
        return (x - a) / (b - a)
    return (d - x) / (d - c)


def clamp(v, lo=0.0, hi=1.0):
    return max(lo, min(hi, v))


def noise_like(seg):
    flat = band(seg['flatness'], 0.16, 0.34, 1.0, 1.2)
    aper = band(1.0 - seg['harm'], 0.30, 0.55, 1.1, 1.2) if seg['harm'] > 0 else 1.0
    return clamp(flat * aper)


def growl_like(seg):
    low = band(seg['f0'], 0, 70, 300, 420) if seg['f0'] > 0 else 1.0
    rough = band(1.0 - seg['harm'], 0.18, 0.38, 1.05, 1.15)
    return clamp(low * rough)


def classify(agg, segs):
    f0 = agg.get('f0', 0.0)
    dur = agg.get('dur', 0.0)
    slope = agg.get('slope', 0.0)
    frange = agg.get('f0_range', 0.0)
    fstd = min(4.5, agg.get('f0_std', 0.0))
    cent = agg.get('centroid', 0.0)
    harm = agg.get('harm', 0.0)
    mod = agg.get('mod', 0.0)
    high = agg.get('high', 0.0)
    count = agg.get('n_segs', 0)
    rise = agg.get('rise', 0.0)
    fall = agg.get('fall', 0.0)
    rfb = rise - fall
    noise = max([noise_like(s) for s in segs], default=0.0)
    growl = max([growl_like(s) for s in segs], default=0.0)

    sc = {}
    sc['hungry'] = (
        0.20 * band(f0, 330, 390, 660, 800)
        + 0.16 * band(dur, 0.25, 0.40, 1.05, 1.45)
        + 0.14 * band(rfb, -3.0, 0.5, 14, 22)
        + 0.12 * band(frange, 2.5, 5, 16, 24)
        + 0.12 * band(harm, 0.55, 0.70, 1.01, 1.05)
        + 0.12 * band(cent, 950, 1150, 2600, 3400)
        + 0.08 * band(count, 0.5, 2, 6, 9)
        + 0.06 * (1 - band(mod, 0.15, 0.3, 1.0, 1.2))
    )
    sc['attention'] = (
        0.22 * band(f0, 330, 420, 760, 920)
        + 0.20 * band(dur, 0.38, 0.55, 0.95, 1.25)
        + 0.18 * band(frange, 0, 0.8, 4.5, 7.5)
        + 0.14 * band(harm, 0.55, 0.72, 1.01, 1.05)
        + 0.12 * band(cent, 550, 700, 1700, 2400)
        + 0.06 * band(rfb, -5, -1.5, 2.5, 6)
        + 0.08 * band(count, 0.5, 1, 2, 3)
    )
    sc['play'] = (
        0.24 * band(dur, 0.05, 0.12, 0.34, 0.50)
        + 0.22 * band(f0, 540, 650, 1250, 1550)
        + 0.16 * band(count, 0.5, 2, 7, 11)
        + 0.12 * band(agg.get('rate', 0.0), 1.4, 2.2, 8, 12)
        + 0.12 * band(cent, 950, 1250, 3600, 4600)
        + 0.08 * band(rfb, -2, 1, 10, 16)
        + 0.06 * band(frange, 1.0, 2.5, 12, 18)
    )
    sc['affection'] = (
        0.22 * band(dur, 0.06, 0.14, 0.85, 1.25)
        + 0.20 * band(f0, 220, 290, 560, 700)
        + 0.20 * band(mod, 0.05, 0.15, 1.05, 1.2)
        + 0.12 * band(harm, 0.55, 0.72, 1.01, 1.05)
        + 0.14 * (1 - band(cent, 1500, 2000, 3500, 4500))
        + 0.12 * band(frange, 0, 0.8, 4.0, 6.5)
    )
    sc['relaxed'] = (
        0.30 * band(dur, 0.75, 1.05, 6.0, 12.0)
        + 0.34 * band(mod, 0.35, 0.55, 1.2, 1.35)
        + 0.18 * (band(f0, 0, 20, 320, 460) if f0 > 0 else 1.0)
        + 0.18 * band(cent, 100, 200, 1000, 1600)
    )
    sc['lonely'] = (
        0.24 * band(dur, 0.60, 0.85, 1.8, 2.6)
        + 0.18 * band(f0, 250, 330, 600, 760)
        + 0.18 * band(-rfb, 0.0, 4.0, 18.0, 28.0)
        + 0.14 * band(frange, 3.0, 6.0, 22, 30)
        + 0.14 * band(harm, 0.55, 0.70, 1.01, 1.05)
        + 0.12 * band(count, 0.5, 1, 4, 7)
    )
    sc['angry'] = (
        0.26 * band(f0, 140, 200, 340, 430)
        + 0.24 * band(harm, 0.35, 0.55, 0.74, 0.86)
        + 0.16 * band(dur, 0.35, 0.50, 1.6, 2.3)
        + 0.12 * band(abs(slope), 0, 6, 30, 55)
        + 0.10 * band(frange, 0, 1.0, 5.0, 8.0)
        + 0.12 * (1 - noise)
    )
    sc['warning'] = (
        0.44 * noise
        + 0.20 * growl
        + 0.12 * band(high, 0.15, 0.30, 1.0, 1.1)
        + 0.12 * band(dur, 0.12, 0.25, 1.6, 2.4)
        + 0.12 * band(mod, 0, 0.05, 0.25, 0.4)
    )
    sc['pain'] = (
        0.34 * band(f0, 780, 900, 1500, 1700)
        + 0.18 * band(dur, 0.35, 0.55, 1.5, 2.1)
        + 0.14 * band(fall, 1.5, 4, 14, 22)
        + 0.12 * band(cent, 900, 1200, 3000, 4000)
        + 0.12 * band(harm, 0.40, 0.60, 0.85, 0.95)
        + 0.10 * band(count, 0.3, 1, 2, 3)
    )
    sc['mating'] = (
        0.24 * band(dur, 0.65, 0.90, 2.0, 3.0)
        + 0.18 * band(f0, 260, 330, 540, 660)
        + 0.20 * band(fstd, 0.5, 0.9, 2.2, 3.4)
        + 0.18 * band(count, 1.5, 2, 9, 14)
        + 0.10 * band(harm, 0.55, 0.70, 1.01, 1.05)
        + 0.10 * band(frange, 2.5, 4, 8, 12)
    )
    ranked = sorted(sc.items(), key=lambda kv: -kv[1])
    top, s1 = ranked[0]
    second, s2 = ranked[1]
    if s1 < 0.45:
        return {'intent': 'unknown', 'guess': top, 'confidence': int(round(clamp(s1 * 60, 10, 45))), 'scores': sc, 'ranked': ranked}
    margin = (s1 - s2) / max(s1, 1e-6)
    conf = (0.35 + 0.60 * s1) * (0.72 + 0.28 * margin)
    conf = int(round(clamp(conf, 0.20, 0.92) * 100))
    return {'intent': top, 'guess': top, 'confidence': conf, 'scores': sc, 'ranked': ranked}


def show(tag, res):
    a = res['agg']
    cl = classify(a, res['segs'])
    r = cl['ranked']
    print('%-28s -> %-10s conf=%2d%% | top3: %s' % (
        tag, cl['intent'], cl['confidence'],
        ', '.join('%s %.2f' % (k, v) for k, v in r[:3])))
    return cl


if __name__ == '__main__':
    print('--- synthetic presets ---')
    for name in ('food', 'happy', 'attention', 'play', 'affection', 'relaxed', 'lonely', 'angry', 'warning', 'pain', 'mating', 'gentle'):
        y = synthesize(name)
        res = analyze(resample(y, 22050, 16000), 16000)
        show('synth:' + name, res)
    print('--- real samples ---')
    for name in ('F_MIN01_EU_FN_BEN01_102.wav', 'I_MIN01_EU_FN_BEN01_106.wav', 'B_BRA01_MC_MN_SIM01_301.wav'):
        x, sr = read_wav('samples/' + name)
        show('real:' + name[:1], analyze(x, sr))
