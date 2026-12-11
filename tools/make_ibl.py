"""Makes the Holo look's lighting for the 3D truck: a dark studio with soft overhead and side panels and a cyan
glow along the horizon, drawn here from numbers (no photo), then run through Filament's cmgen (same version as
the app's Filament) into the cube map the app loads.

    python3 tools/make_ibl.py /path/to/filament/bin/cmgen

Writes app/src/main/assets/scene/holo_ibl.ktx, and the Drive scene's garage_ibl.ktx and highway_ibl.ktx the same
way, and prints each light's spherical harmonics."""
import math, os, shutil, struct, subprocess, sys, tempfile

import numpy as np

W, H = 1024, 512


def environment():
    v = (np.arange(H) + 0.5) / H                    # 0 at the top
    u = (np.arange(W) + 0.5) / W
    el = (0.5 - v)[:, None] * math.pi               # elevation, +pi/2 straight up
    az = (u[None, :] - 0.5) * 2 * math.pi           # azimuth
    img = np.zeros((H, W, 3), np.float32)
    img[:] = (0.010, 0.016, 0.026)                  # the dark room
    up = np.clip(el / (math.pi / 2), 0, 1)
    img += up[..., None] * np.array([0.02, 0.04, 0.06], np.float32)
    # a big soft panel overhead
    over = np.exp(-((math.pi / 2 - el) / 0.45) ** 4)
    img += over[..., None] * np.array([2.6, 2.7, 2.8], np.float32)
    # four tall strip panels round the sides, so paint and glass catch a line of light from any side
    for a0 in (math.radians(45), math.radians(135), math.radians(-45), math.radians(-135)):
        d = np.angle(np.exp(1j * (az - a0)))
        strip = np.exp(-(d / 0.16) ** 6) * np.exp(-((el - 0.45) / 0.33) ** 6)
        img += strip[..., None] * np.array([1.5, 1.6, 1.7], np.float32)
    # the hologram's cyan, low round the horizon
    band = np.exp(-((el - 0.05) / 0.10) ** 2)
    img += band[..., None] * np.array([0.10, 0.45, 0.60], np.float32)
    # a dark floor with a faint cyan sheen
    floor = np.clip(-el / 0.2, 0, 1)
    img = img * (1 - floor[..., None] * 0.85) + floor[..., None] * np.array([0.006, 0.02, 0.03], np.float32)
    return img


def grid():
    v = (np.arange(H) + 0.5) / H
    u = (np.arange(W) + 0.5) / W
    return (0.5 - v)[:, None] * math.pi, (u[None, :] - 0.5) * 2 * math.pi + np.zeros((H, 1))


def garage():
    """A closed garage: grey walls, a dark ceiling with four bright light bars, a pale concrete floor."""
    el, az = grid()
    img = np.zeros((H, W, 3), np.float32)
    img[:] = (0.34, 0.35, 0.36)                                     # the walls
    low = np.clip((0.02 - el) / 0.12, 0, 1)                          # dark band low on the walls
    img = img * (1 - low[..., None] * 0.7)
    ceil = np.clip((el - 0.55) / 0.1, 0, 1)
    img = img * (1 - ceil[..., None]) + ceil[..., None] * np.array([0.03, 0.03, 0.035], np.float32)
    for a0 in (math.radians(40), math.radians(140), math.radians(-40), math.radians(-140)):
        d = np.angle(np.exp(1j * (az - a0)))
        bar = np.exp(-(d / 0.07) ** 4) * np.exp(-((el - 1.0) / 0.26) ** 4)
        img += bar[..., None] * np.array([9.0, 9.4, 10.0], np.float32)
    floor = np.clip(-el / 0.15, 0, 1)
    img = img * (1 - floor[..., None]) + floor[..., None] * np.array([0.20, 0.20, 0.205], np.float32)
    return img


def highway():
    """Open road late in the day: blue overhead, warm haze at the horizon, a low sun, grey road below."""
    el, az = grid()
    el = el + np.zeros((1, W))
    t = np.clip(el / (math.pi / 2), 0, 1)
    top, haze = np.array([0.16, 0.30, 0.62], np.float32), np.array([1.05, 0.80, 0.58], np.float32)
    k = (1 - t) ** 3
    img = (top * (1 - k[..., None]) + haze * k[..., None]).astype(np.float32) * 1.4
    d = np.arccos(np.clip(np.sin(el) * math.sin(0.30) + np.cos(el) * math.cos(0.30) * np.cos(az - math.radians(-50)), -1, 1))
    img += np.exp(-(d / 0.035) ** 2)[..., None] * np.array([60.0, 44.0, 26.0], np.float32)       # the sun
    img += np.exp(-(d / 0.35) ** 2)[..., None] * np.array([0.9, 0.6, 0.3], np.float32)           # its glow
    trees = np.clip((0.10 - el) / 0.05, 0, 1) * np.clip((el + 0.01) / 0.02, 0, 1)
    img = img * (1 - trees[..., None] * 0.75) + trees[..., None] * 0.75 * np.array([0.10, 0.15, 0.06], np.float32)
    ground = np.clip(-el / 0.03, 0, 1)
    img = img * (1 - ground[..., None]) + ground[..., None] * np.array([0.13, 0.13, 0.135], np.float32)
    return img


def rle_line(channel):
    out = bytearray()
    i, n = 0, len(channel)
    while i < n:
        run = 1
        while i + run < n and run < 127 and channel[i + run] == channel[i]:
            run += 1
        if run >= 3:
            out += bytes((128 + run, channel[i]))
            i += run
            continue
        j = i
        while j < n and j - i < 128:
            if j + 2 < n and channel[j] == channel[j + 1] == channel[j + 2]:
                break
            j += 1
        out += bytes((j - i,)) + bytes(channel[i:j])
        i = j
    return out


def write_hdr(path, img):
    m = img.max(axis=2)
    e = np.where(m > 1e-32, np.floor(np.log2(np.maximum(m, 1e-32))) + 1, 0)
    scale = np.where(m > 1e-32, 256.0 / np.exp2(e), 0)
    rgbe = np.zeros((H, W, 4), np.uint8)
    rgbe[..., :3] = np.clip(img * scale[..., None], 0, 255).astype(np.uint8)
    rgbe[..., 3] = np.where(m > 1e-32, e + 128, 0).astype(np.uint8)
    with open(path, 'wb') as f:
        f.write(b'#?RADIANCE\nFORMAT=32-bit_rle_rgbe\n\n-Y %d +X %d\n' % (H, W))
        for y in range(H):
            f.write(bytes((2, 2, W >> 8, W & 255)))
            for c in range(4):
                f.write(rle_line(rgbe[y, :, c].tolist()))


def main():
    cmgen = sys.argv[1]
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    out = os.path.join(root, 'app', 'src', 'main', 'assets', 'scene')
    os.makedirs(out, exist_ok=True)
    for name, make in (('holo', environment), ('garage', garage), ('highway', highway)):
        with tempfile.TemporaryDirectory() as tmp:
            hdr = os.path.join(tmp, name + '.hdr')
            write_hdr(hdr, make())
            deploy = os.path.join(tmp, name)        # cmgen names its files after this folder
            subprocess.run([cmgen, '--quiet', '--format=ktx', '--size=128', '--deploy=' + deploy, hdr], check=True)
            shutil.copy(os.path.join(deploy, name + '_ibl.ktx'), os.path.join(out, name + '_ibl.ktx'))
            sh = os.path.join(deploy, 'sh.txt')
            if os.path.exists(sh):
                print(open(sh).read())
        print('wrote', os.path.join(out, name + '_ibl.ktx'))


if __name__ == '__main__':
    main()
