import math
import cat_dsp as c
from classifier import classify

cases = [
    ('male_flat', 130.0, (0.90, 1.00, 1.05, 0.92), 1.1, 2),
    ('female_rise', 220.0, (0.85, 1.05, 1.25, 0.95), 1.0, 3),
    ('excited_high', 300.0, (0.92, 1.20, 1.35, 0.95), 0.7, 3),
    ('question_tail', 190.0, (0.95, 1.05, 1.15, 1.35), 1.0, 2),
]
for tag, f0, contour, dur, syl in cases:
    v = c.make_fake_voice(f0, contour, dur, syl)
    meow, extra = c.voice_to_meow(v, 16000)
    if meow is None:
        print(tag, '-> None')
        continue
    cat, env = extra
    r = c.analyze(c.resample(meow, 22050, 16000), 16000)
    cl = classify(r['agg'], r['segs'])
    print('%-14s voice_f0=%.0f -> meow len=%.2fs f0 %.0f..%.0fHz | features segs=%d dur=%.2f f0=%.0f rng=%.1f slope=%.1f => %s (%d%%) [%s]' % (
        tag, f0, len(meow) / 22050.0, min(cat), max(cat), r['agg'].get('n_segs', 0), r['agg'].get('dur', 0), r['agg'].get('f0', 0),
        r['agg'].get('f0_range', 0), r['agg'].get('slope', 0), cl['intent'], cl['confidence'],
        ', '.join('%s %.2f' % kv for kv in cl['ranked'][:2])))
# write one for sanity listening if needed
v = c.make_fake_voice(220.0, (0.85, 1.05, 1.25, 0.95), 1.0, 3)
meow, _ = c.voice_to_meow(v, 16000)
c.write_wav('out_voice_meow.wav', meow, 22050)
print('written out_voice_meow.wav', round(len(meow) / 22050.0, 2), 's')
