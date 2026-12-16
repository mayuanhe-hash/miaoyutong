import cat_dsp as c
from eval_all import classify

keys = ['n_segs', 'f0', 'dur', 'peak_db', 'mean_db', 'slope', 'rise', 'fall', 'f0_range', 'f0_std', 'centroid', 'flatness', 'harm', 'mod', 'attack_ms', 'high', 'rate']
print('%-14s %s' % ('sample', ' '.join('%7s' % k[:7] for k in keys)))
rows = []
for name in ('food', 'happy', 'attention', 'play', 'affection', 'relaxed', 'lonely', 'angry', 'warning', 'pain', 'mating', 'gentle'):
    y = c.synthesize(name)
    r = c.analyze(c.resample(y, 22050, 16000), 16000)
    rows.append(('S:' + name, r))
for name in ('F_MIN01_EU_FN_BEN01_102.wav', 'I_MIN01_EU_FN_BEN01_106.wav', 'B_BRA01_MC_MN_SIM01_301.wav'):
    x, sr = c.read_wav('samples/' + name)
    rows.append(('R:' + name[0], c.analyze(x, sr)))
for tag, r in rows:
    a = r['agg']; cl = classify(a, r['segs'])
    vals = []
    for k in keys:
        v = a.get(k, 0)
        vals.append('%7.2f' % v if isinstance(v, float) else '%7d' % v)
    print('%-14s %s  => %-9s %2d%%  [%s]' % (tag, ' '.join(vals), cl['intent'], cl['confidence'], ', '.join('%s %.2f' % kv for kv in cl['ranked'][:3])))
