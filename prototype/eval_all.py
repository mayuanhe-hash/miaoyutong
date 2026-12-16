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
    """Hiss-likeness 0..1 for one segment."""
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
    peak = agg.get('peak_db', -60.0)
    mean = agg.get('mean_db', -60.0)
    slope = agg.get('slope', 0.0)
    frange = agg.get('f0_range', 0.0)
    fstd = min(4.5, agg.get('f0_std', 0.0))
    cent = agg.get('centroid', 0.0)
    flat = agg.get('flatness', 0.0)
    harm = agg.get('harm', 0.0)
    mod = agg.get('mod', 0.0)
    high = agg.get('high', 0.0)
    rate = agg.get('rate', 0.0)
    count = agg.get('n_segs', 0)
    attack = agg.get('attack_ms', 0.0)
    rise = agg.get('rise', 0.0)
    fall = agg.get('fall', 0.0)
    noise = max([noise_like(s) for s in segs], default=0.0)
    growl = max([growl_like(s) for s in segs], default=0.0)
    voiced_any = agg.get('voiced_segs', 0) > 0

    sc = {}
    # 1 hungry 饥饿求食
    sc['hungry'] = (
        0.18 * band(f0, 300, 390, 660, 820)
        + 0.16 * band(dur, 0.25, 0.40, 0.95, 1.35)
        + 0.14 * band(peak, -30, -22, -8, -3)
        + 0.14 * band(rise, 0.5, 2.5, 12, 20)
        + 0.10 * band(frange, 2.5, 5, 16, 24)
        + 0.10 * band(harm, 0.55, 0.72, 1.01, 1.05)
        + 0.10 * band(cent, 1000, 1150, 2600, 3400)
        + 0.08 * band(count, 0.5, 2, 6, 9)
    )
    # 2 attention 求关注/撒娇
    sc['attention'] = (
        0.20 * band(f0, 330, 430, 780, 950)
        + 0.18 * band(dur, 0.35, 0.55, 1.15, 1.6)
        + 0.18 * band(peak, -36, -28, -19, -13)
        + 0.14 * band(frange, 0, 1.5, 7, 12)
        + 0.16 * band(harm, 0.55, 0.72, 1.01, 1.05)
        + 0.14 * band(cent, 700, 900, 1900, 2600)
    )
    # 3 play 想玩/兴奋
    sc['play'] = (
        0.24 * band(dur, 0.05, 0.12, 0.36, 0.55)
        + 0.24 * band(f0, 520, 650, 1250, 1600)
        + 0.14 * band(count, 0.5, 2, 7, 11)
        + 0.14 * band(cent, 1300, 1700, 3800, 4800)
        + 0.14 * band(rise, 0.3, 2.0, 10, 16)
        + 0.10 * band(peak, -30, -22, -6, -2)
    )
    # 4 affection 亲昵/撒娇
    sc['affection'] = (
        0.22 * band(dur, 0.08, 0.16, 0.85, 1.3)
        + 0.20 * band(f0, 230, 300, 560, 720)
        + 0.18 * band(mod, 0.06, 0.18, 1.0, 1.2)
        + 0.14 * band(harm, 0.55, 0.72, 1.01, 1.05)
        + 0.14 * band(mean, -34, -26, -14, -9)
        + 0.12 * band(cent, 500, 700, 1700, 2500)
    )
    # 5 relaxed 放松满足（呼噜）
    sc['relaxed'] = (
        0.30 * band(dur, 0.75, 1.05, 6.0, 12.0)
        + 0.32 * band(mod, 0.22, 0.45, 1.2, 1.35)
        + 0.16 * (band(f0, 0, 20, 320, 460) if f0 > 0 else 1.0)
        + 0.22 * band(cent, 100, 200, 1000, 1600)
    )
    # 6 lonely 孤单呼唤
    sc['lonely'] = (
        0.26 * band(dur, 0.55, 0.80, 1.6, 2.4)
        + 0.18 * band(f0, 250, 340, 600, 760)
        + 0.16 * band(fall, 0.5, 3, 16, 26)
        + 0.14 * band(frange, 3, 6, 22, 30)
        + 0.12 * band(peak, -26, -18, -5, -2)
        + 0.14 * band(harm, 0.55, 0.72, 1.01, 1.05)
    )
    # 7 angry 生气/不满
    sc['angry'] = (
        0.24 * band(f0, 110, 180, 390, 500)
        + 0.22 * band(harm, 0.25, 0.50, 0.72, 0.88)
        + 0.16 * band(peak, -24, -16, -4, -1)
        + 0.18 * band(dur, 0.35, 0.50, 1.8, 2.6)
        + 0.10 * band(abs(slope), 0, 8, 45, 75)
        + 0.10 * band(cent, 300, 500, 1600, 2300)
    )
    # 8 warning 警告戒备（哈气/低吼）
    sc['warning'] = (
        0.42 * noise
        + 0.20 * band(peak, -24, -16, -4, -1)
        + 0.14 * band(high, 0.15, 0.30, 1.0, 1.1)
        + 0.12 * band(dur, 0.12, 0.25, 1.6, 2.4)
        + 0.12 * growl
    )
    # 9 pain 疼痛不适
    sc['pain'] = (
        0.30 * band(f0, 740, 900, 1500, 1700)
        + 0.20 * band(attack, 0, 25, 80, 130)
        + 0.18 * band(peak, -22, -14, -4, -1)
        + 0.16 * band(dur, 0.35, 0.55, 1.8, 2.6)
        + 0.16 * band(harm, 0.30, 0.50, 0.75, 0.90)
    )
    # 10 mating 发情呼唤
    sc['mating'] = (
        0.26 * band(dur, 0.55, 0.85, 2.2, 3.2)
        + 0.18 * band(f0, 240, 320, 530, 680)
        + 0.22 * band(fstd, 0.5, 0.9, 3.5, 6.0)
        + 0.12 * band(count, 1.5, 2, 9, 14)
        + 0.12 * band(peak, -28, -20, -5, -2)
        + 0.10 * band(harm, 0.50, 0.68, 1.01, 1.05)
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
    print('--- synthetic presets (22.05k -> 16k -> analyze -> classify) ---')
    for name in ('food', 'happy', 'attention', 'play', 'affection', 'relaxed', 'lonely', 'angry', 'warning', 'pain', 'mating', 'gentle'):
        y = synthesize(name)
        res = analyze(resample(y, 22050, 16000), 16000)
        cl = show('synth:' + name, res)
        a = res['agg']
        if name in ('food', 'play', 'affection', 'relaxed', 'warning', 'pain', 'mating', 'angry'):
            print('      agg: f0=%.0f dur=%.2f cnt=%d peak=%.1f mean=%.1f slope=%.1f rng=%.1f std=%.2f cent=%.0f flat=%.3f harm=%.2f mod=%.2f att=%.0fms high=%.2f' % (
                a.get('f0', 0), a.get('dur', 0), a.get('n_segs', 0), a.get('peak_db', -99), a.get('mean_db', -99), a.get('slope', 0), a.get('f0_range', 0), a.get('f0_std', 0), a.get('centroid', 0), a.get('flatness', 0), a.get('harm', 0), a.get('mod', 0), a.get('attack_ms', 0), a.get('high', 0)))
    print('--- real samples ---')
    for name in ('F_MIN01_EU_FN_BEN01_102.wav', 'I_MIN01_EU_FN_BEN01_106.wav', 'B_BRA01_MC_MN_SIM01_301.wav'):
        x, sr = read_wav('samples/' + name)
        res = analyze(x, sr)
        cl = show('real:' + name[:1], res)
        print('      segs:', [(round(s['dur'], 2), round(s['f0']), round(s['mod'], 2), round(s['noise_like'], 2), round(s['harm'], 2)) for s in res['segs']])
