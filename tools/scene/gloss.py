"""Paints g_gloss: the truck's faint reflection in the garage's sealed floor, as the app's camera sees it.

    preview.html?where=1&truck=<glb>&env=<garage.hdr>&mirror=1   -> save window.PNG as mirror.png
    python3 tools/scene/gloss.py mirror.png

mirror.png is the truck alone, upside down under the floor, from the app's garage camera (preview.html's own).
Each point of the floor patch (DriveArt.GLOSS_W by GLOSS_L, under the truck) takes the colour the camera sees
through it, blurred as a scuffed floor would and fading away from the truck. The app shows it as one more flat
see-through sheet, so the reflection costs no more than the shadow does. It is right from the camera's usual
spot and close to right as the view swings a few degrees; only the picture goes in the repo, never the model."""
import math, os, sys

import numpy as np
from PIL import Image, ImageFilter

W_M, L_M = 9.0, 11.0                    # DriveArt.GLOSS_W, GLOSS_L
PX = 40                                 # texels per metre before the blur
STRENGTH = 0.34                         # how much of the truck a clean sealed floor gives back at this angle
# preview.html's camera: 38 degrees tall, yaw 45, 5 degrees up, 10.3 m from a point 1.07 m over the truck's middle
FOV, YAW, EL, DIST, AIM_Y = 38.0, 45.0, 5.0, 10.3, 1.07

src = Image.open(sys.argv[1]).convert('RGBA')
sw, sh = src.size
a = np.asarray(src, np.float32) / 255.0
yaw, el = math.radians(YAW), math.radians(EL)
eye = np.array([DIST * math.cos(el) * math.sin(yaw), AIM_Y + DIST * math.sin(el), DIST * math.cos(el) * math.cos(yaw)])
fwd = np.array([0, AIM_Y, 0]) - eye
fwd /= np.linalg.norm(fwd)
right = np.cross(fwd, [0, 1, 0])
right /= np.linalg.norm(right)
up = np.cross(right, fwd)
w, h = int(W_M * PX), int(L_M * PX)
# texel (column, row) -> floor point: u runs along +x, v = 1 at the patch's near corner (-z), as the sheet's uvs do
x = (np.arange(w) + 0.5) / w * W_M - W_M / 2
z = (1 - (np.arange(h) + 0.5) / h) * L_M - L_M / 2
X, Z = np.meshgrid(x, z)
P = np.dstack([X, np.zeros_like(X), Z]) - eye
depth = P @ fwd
f = 1 / math.tan(math.radians(FOV) / 2)
sx = ((P @ right) / depth * f / (sw / sh) * 0.5 + 0.5) * sw
sy = (0.5 - (P @ up) / depth * f * 0.5) * sh
ok = (sx >= 0) & (sx < sw - 1) & (sy >= 0) & (sy < sh - 1)
out = a[np.clip(sy.astype(int), 0, sh - 1), np.clip(sx.astype(int), 0, sw - 1)] * ok[..., None]
# fades with distance from the truck's footprint (about 1.9 by 4.6 m): a real floor's scuffs spread it out
away = np.hypot(np.maximum(np.abs(X) - 0.95, 0), np.maximum(np.abs(Z) - 2.3, 0))
out[..., 3] *= STRENGTH * np.exp(-away / 1.6)
im = Image.fromarray((np.clip(out, 0, 1) * 255).astype(np.uint8), 'RGBA')
# premultiplied while it is blurred, so the edge does not pick up the empty colour
pre = np.asarray(im, np.float32) / 255.0
pre[..., :3] *= pre[..., 3:]
blur = np.asarray(Image.fromarray((pre * 255).astype(np.uint8), 'RGBA').filter(ImageFilter.GaussianBlur(PX * 0.11)), np.float32) / 255.0
blur[..., :3] /= np.maximum(blur[..., 3:], 1e-4)
res = Image.fromarray((np.clip(blur, 0, 1) * 255).astype(np.uint8), 'RGBA').resize((w * 3 // 4, h * 3 // 4), Image.LANCZOS)
dst = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))), 'app', 'src', 'main', 'assets', 'scene',
                   'drive', 'g_gloss.webp')
res.save(dst, quality=84, method=6)
print('wrote', dst, res.size, os.path.getsize(dst) // 1024, 'KB')
