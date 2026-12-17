"""Makes the Drive scene's lighting maps from the scenery itself, so the truck's paint, chrome and glass mirror
the garage's real light tubes and walls and the highway's real sky and tree line (not a stand-in studio).

    java -cp <core classes> com.strickland.jeepdash.core.DriveArt  > sheets.json
    java -cp <core classes> com.strickland.jeepdash.core.DayLight  > looks.json
    python3 tools/scene/env.py /path/to/filament/bin/cmgen [folder for the .hdr panoramas]

Stands where the truck does, looks every way, and paints what each sheet of DriveArt shows there (the pictures
in the app's assets) into a panorama; the bright parts (tubes, the window, the sky near the sun) are pushed past
white so they glint. cmgen (the app's Filament version) turns each panorama into the cube map the app loads:
garage_ibl.ktx, and one highway_<look>_ibl.ktx per look of DayLight. Panorama: the middle column is the way the
Jeep's nose points (+z), columns to its right turn toward -x, rows are height: a panorama seen from inside, which
is what cmgen expects."""
import json, math, os, shutil, subprocess, sys, tempfile

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from make_ibl import write_hdr, W, H      # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
ART = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'scene', 'drive')
EYE = np.array([0.0, 1.0, 0.0])           # the middle of the truck's side
# The upper half's mean brightness each map is brought to (what the first, hand-drawn maps had, so the app's
# light levels carry over).
LEVEL = {'garage': 0.38, 'highway': 0.67}


def lin(c):
    c = np.asarray(c, np.float32) / 255.0
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def picture(name):
    im = Image.open(os.path.join(ART, name + '.webp')).convert('RGBA')
    a = np.asarray(im, np.float32)
    return np.dstack([lin(a[..., :3]), a[..., 3:] / 255.0])


def rays():
    v = (np.arange(H) + 0.5) / H
    u = (np.arange(W) + 0.5) / W
    el = ((0.5 - v) * math.pi)[:, None] + np.zeros((1, W))
    az = ((u - 0.5) * 2 * math.pi)[None, :] + np.zeros((H, 1))
    # cmgen mirrors a panorama (it expects one seen from inside), so the middle is +z and to its right is -x
    return np.dstack([-np.sin(az) * np.cos(el), np.sin(el), np.cos(az) * np.cos(el)])


def panorama(sheets, where, paint):
    """paint(sheet, rgba, distance) -> rgba as shown. Nearest sheets drawn last."""
    d = rays()
    hits = []
    for s in sheets:
        if not (s['where'] & where) or s['picture'] == 'tv' or s['name'] in ('blob', 'g_shadow', 'g_gloss'):
            continue
        p = np.array(s['corners'], float).reshape(4, 3)
        uv = np.array(s['uvs'], float).reshape(4, 2)
        e1, e2 = p[1] - p[0], p[3] - p[0]
        n = np.cross(e1, e2)
        den = d @ n
        t = ((p[0] - EYE) @ n) / np.where(np.abs(den) < 1e-9, 1e-9, den)
        hit = EYE + d * t[..., None] - p[0]
        a, b = (hit @ e1) / (e1 @ e1), (hit @ e2) / (e2 @ e2)
        ok = (t > 0) & (a >= 0) & (a <= 1) & (b >= 0) & (b <= 1)
        if not ok.any():
            continue
        tex = picture(s['picture'] + ('_1' if s['smeared'] else ''))
        th, tw = tex.shape[:2]
        uu = uv[0, 0] + a * (uv[1, 0] - uv[0, 0]) + b * (uv[3, 0] - uv[0, 0])
        vv = uv[0, 1] + a * (uv[1, 1] - uv[0, 1]) + b * (uv[3, 1] - uv[0, 1])
        uu, vv = uu - np.floor(uu), vv - np.floor(vv)       # repeating strips wrap; the rest stay inside 0..1
        x = np.clip((uu * tw).astype(int), 0, tw - 1)
        y = np.clip((vv * th).astype(int), 0, th - 1)
        hits.append((float(np.median(t[ok])), s, ok, tex[y, x], t))
    img = np.zeros((H, W, 3), np.float32)
    for _, s, ok, rgba, t in sorted(hits, key=lambda h: -h[0]):
        rgba = paint(s, rgba, t)
        al = (rgba[..., 3] * ok)[..., None]
        img = img * (1 - al) + rgba[..., :3] * al
    return img, d


def glint(img, start, gain):
    """Pushes what is nearly white past white: a painted tube is a real light."""
    lum = img @ np.array([0.2126, 0.7152, 0.0722], np.float32)
    k = np.clip((lum - start) / (1 - start), 0, 1) ** 2
    return img * (1 + k[..., None] * gain)


def garage(sheets):
    img, _ = panorama(sheets, 1, lambda s, c, t: c)
    return glint(img, 0.72, 11.0) * 1.15


def highway(sheets, look):
    tint, haze = np.array(look['tint'], np.float32), np.array(look['haze'], np.float32)
    stops = look['sky']

    def paint(s, c, t):
        c = c.copy()
        if s['picture'] == 'hw_sky':
            return c            # painted below, from the look's own colours
        c[..., :3] *= tint
        if s['hazy']:
            f = np.clip((t - 90) / 420, 0, 1)[..., None]
            c[..., :3] = c[..., :3] * (1 - f) + haze * f
        return c

    d = rays()
    # the sky first: the look's gradient by height, as pack.py paints hw_sky_<look>
    hgt = (EYE[1] + d[..., 1] / np.maximum(1e-6, np.hypot(d[..., 0], d[..., 2])) * 340.0)
    v = np.clip((144.0 - hgt) / 150.0, 0, 1)
    sky = np.zeros((H, W, 3), np.float32)
    for (a, *ca), (b, *cb) in zip(stops, stops[1:]):
        m = (v >= a) & (v <= b)
        k = ((v - a) / max(1e-9, b - a))[..., None]
        sky = np.where(m[..., None], lin(ca) * (1 - k) + lin(cb) * k, sky)
    sky = np.where((d[..., 1] > 0.38)[..., None], lin(stops[0][1:]), sky)       # straight up, past the sheets' top
    img, _ = panorama([s for s in sheets if s['picture'] != 'hw_sky'], 2, paint)
    cover, _ = panorama([s for s in sheets if s['picture'] != 'hw_sky'], 2,
                        lambda s, c, t: np.dstack([np.ones_like(c[..., :3]), c[..., 3:]]))
    cover = cover[..., :1]
    img = sky * (1 - cover) * 1.6 + img
    # the sun's glow (the sun itself is the app's own light, so its glint is not doubled)
    sd = -np.array(look['sunDir'], float)
    sd /= np.linalg.norm(sd)
    ang = np.arccos(np.clip(d @ sd, -1, 1))
    power = look['sunLux'] / 60000.0
    col = np.array(look['sunColor'], np.float32)
    img += (1 - cover) * (np.exp(-(ang / 0.05) ** 2)[..., None] * 14.0 + np.exp(-(ang / 0.4) ** 2)[..., None] * 0.7) * col * power
    return img


def main():
    cmgen = sys.argv[1]
    keep = sys.argv[2] if len(sys.argv) > 2 else None
    sheets = json.load(open(os.path.join(HERE, 'sheets.json')))
    looks = json.load(open(os.path.join(HERE, 'looks.json')))
    out = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'scene')
    jobs = [('garage', garage(sheets), 256)] + [('highway_' + l['name'], highway(sheets, l), 128) for l in looks]
    for name, img, size in jobs:
        # every map leaves here about as bright as the others; the app's lux per look (DayLight) sets the level
        img = img * (LEVEL[name.split('_')[0]] / max(1e-6, float(img[: H // 2].mean())))
        print(name, 'mean', round(float(img.mean()), 3), 'max', round(float(img.max()), 1))
        with tempfile.TemporaryDirectory() as tmp:
            hdr = os.path.join(tmp, name + '.hdr')
            write_hdr(hdr, img.astype(np.float32))
            if keep:
                os.makedirs(keep, exist_ok=True)
                shutil.copy(hdr, os.path.join(keep, name + '.hdr'))
            deploy = os.path.join(tmp, name)
            subprocess.run([cmgen, '--quiet', '--format=ktx', '--size=%d' % size, '--deploy=' + deploy, hdr], check=True)
            shutil.copy(os.path.join(deploy, name + '_ibl.ktx'), os.path.join(out, name + '_ibl.ktx'))
        print('wrote', name + '_ibl.ktx')


if __name__ == '__main__':
    main()
