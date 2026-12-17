"""Packs bake.js's PNGs as WebP into the app's assets, and paints the pictures that need no 3D: the skies (one per look of DayLight, from looks.json) and
the soft shadow under the truck.   python3 tools/scene/pack.py <png folder>"""
import json, os, sys
from PIL import Image, ImageFilter

src = sys.argv[1]
out = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))), 'app', 'src', 'main', 'assets', 'scene', 'drive')
os.makedirs(out, exist_ok=True)
for f in sorted(os.listdir(src)):
    if not f.endswith('.png') or f == 'sheet.png' or f.startswith('a_'):      # a_*: the unlit pass gi.py works from
        continue
    im = Image.open(os.path.join(src, f))
    alpha = im.mode == 'RGBA' and im.getextrema()[3][0] < 255
    im.convert('RGBA' if alpha else 'RGB').save(os.path.join(out, f[:-4] + '.webp'), quality=86, method=6)

# the sky, one picture per look of DayLight (looks.json), top row first: overhead to the horizon's haze, then the
# far ground's colour below it
for look in json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'looks.json'))):
    stops = [(s[0], tuple(s[1:])) for s in look['sky']]
    sky = Image.new('RGB', (4, 256))
    for y in range(256):
        t = y / 255
        for (a, ca), (b, cb) in zip(stops, stops[1:]):
            if a <= t <= b:
                k = (t - a) / (b - a)
                sky.paste(tuple(round(ca[i] + (cb[i] - ca[i]) * k) for i in range(3)), (0, y, 4, y + 1))
    sky.save(os.path.join(out, 'hw_sky_' + look['name'] + '.webp'), quality=92)

blob = Image.new('L', (128, 256), 0)
blob.paste(215, (30, 40, 98, 216))
blob = blob.filter(ImageFilter.GaussianBlur(16))
sh = Image.new('RGBA', blob.size, (0, 0, 0, 0))
sh.putalpha(blob)
sh.save(os.path.join(out, 'blob.webp'), quality=90)
print('packed', len(os.listdir(out)), 'files,', sum(os.path.getsize(os.path.join(out, f)) for f in os.listdir(out)) // 1024, 'KB')
