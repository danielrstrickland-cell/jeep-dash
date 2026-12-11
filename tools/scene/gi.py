"""Ray-traced light for the garage pictures. bake.js (PASS=albedo) paints the room unlit and writes its shape; this
follows light from the ceiling tubes and the window as it bounces round the room, and multiplies the result in, so the
pictures get soft shadows under the benches, light spill on the walls and floor, and darker corners. With a truck GLB it
also paints the truck's real contact shadow (g_shadow). All of it is baked: the app still draws flat pictures.
Needs: pip install embreex numpy pillow scipy
    python3 tools/scene/gi.py <folder from bake.js> [truck.glb]"""
import sys, os, json, struct, numpy as np
from PIL import Image
from scipy import ndimage
from embreex import rtcore_scene as rtcs
from embreex.mesh_construction import TriangleMesh

src = sys.argv[1]
BOUNCES, EPS, CLAMP = 3, 2e-3, 0.5
SHEETS = ('floor', 'ceil', 'back', 'front', 'left', 'right')
PASSES, SOFT, SOFT_PASSES = 10, 4, 48          # straight light: passes per point; bounced light: worked out this many times coarser, then smoothed
LEVEL = 1.6                                       # average light on the floor, as a multiple of plain colour
TUBE = 1.0                                        # how bright the tubes are; the pictures are levelled afterwards
room = json.load(open(os.path.join(src, 'room_floor.json')))

def build(meshes, extra=None):
    P, I, C, G, K, o = [], [], [], [], [], 0
    for mi, m in enumerate(meshes):
        p = np.array(m['pos'], np.float32).reshape(-1, 3); i = np.array(m['idx'], np.int32).reshape(-1, 3)
        P.append(p); I.append(i + o); o += len(p); C.append(np.tile(np.array(m['color'], np.float32), (len(i), 1))); G.append(np.full(len(i), m['glow'])); K.append(np.full(len(i), mi))
    if extra is not None:
        p, i = extra; P.append(p.astype(np.float32)); I.append(i.astype(np.int32) + o); C.append(np.tile(np.float32([0.25, 0.24, 0.2]), (len(i), 1))); G.append(np.zeros(len(i), bool)); K.append(np.full(len(i), -1))
    P, I, C, G, K = np.concatenate(P), np.concatenate(I), np.concatenate(C), np.concatenate(G), np.concatenate(K)
    sc = rtcs.EmbreeScene(); TriangleMesh(sc, np.ascontiguousarray(P), np.ascontiguousarray(I))
    t = P[I]; n = np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0]); area = np.linalg.norm(n, axis=1) / 2; n /= np.maximum(2 * area[:, None], 1e-12)
    lamps = [np.nonzero(G & (K == k))[0] for k in np.unique(K[G])]
    return dict(sc=sc, tri=t, n=n, area=area, lamps=lamps, col=np.minimum(C, 0.9), glow=G, emit=np.where(G[:, None], C * TUBE, 0).astype(np.float32))

def frame(n):
    a = np.where(np.abs(n[:, :1]) < 0.9, [[1.0, 0, 0]], [[0, 1.0, 0]]); t = np.cross(n, a); t /= np.linalg.norm(t, axis=1, keepdims=True)
    return t, np.cross(n, t)

def direct(S, x, n, rng, lamps=None):
    """light arriving straight from the lamps: one random point on each lamp (or on one lamp picked at random) per call"""
    E = np.zeros((len(x), 3), np.float32)
    pick = S['lamps'] if lamps is None else [S['lamps'][i] for i in lamps]
    for lt in pick:
        cdf = np.cumsum(S['area'][lt]); A = cdf[-1]
        k = lt[np.minimum(np.searchsorted(cdf, rng.random(len(x)) * A), len(lt) - 1)]
        u, v = rng.random(len(x)), rng.random(len(x)); f = u + v > 1; u[f], v[f] = 1 - u[f], 1 - v[f]
        y = S['tri'][k, 0] + u[:, None] * (S['tri'][k, 1] - S['tri'][k, 0]) + v[:, None] * (S['tri'][k, 2] - S['tri'][k, 0])
        d = y - x; r = np.linalg.norm(d, axis=1); d /= np.maximum(r[:, None], 1e-9)
        cx = np.einsum('ij,ij->i', d, n); cy = np.abs(np.einsum('ij,ij->i', d, S['n'][k]))
        ok = (cx > 1e-4) & (r > 0.03)
        if not ok.any(): continue
        o = (x[ok] + n[ok] * EPS).astype(np.float32)
        hit = S['sc'].run(o, d[ok].astype(np.float32), dists=(r[ok] - 2 * EPS).astype(np.float32), query='OCCLUDED')
        idx = np.nonzero(ok)[0][hit < 0]
        E[idx] += S['emit'][k[idx]] * (cx[idx] * cy[idx] / np.maximum(r[idx] ** 2, 0.09) * A)[:, None] * (1 if lamps is None else len(S['lamps']) / len(lamps))
    return E

def straight(S, x, n, passes, seed):
    rng = np.random.default_rng(seed); out = np.zeros((len(x), 3), np.float64)
    for _ in range(passes): out += direct(S, x, n, rng)
    return (out / passes).astype(np.float32)

def bounced(S, x, n, passes, seed):
    """light that reaches each point after bouncing off the room (up to BOUNCES times), averaged over the passes"""
    rng = np.random.default_rng(seed); out = np.zeros((len(x), 3), np.float64)
    for _ in range(passes):
        px, pn = x, n; thr = np.ones((len(x), 3), np.float32); alive = np.arange(len(x)); E = np.zeros((len(x), 3), np.float32)
        for b in range(BOUNCES):
            t, bt = frame(pn); u1, u2 = rng.random(len(px)), rng.random(len(px)); r_, ph = np.sqrt(u1), 2 * np.pi * u2
            d = (r_ * np.cos(ph))[:, None] * t + (r_ * np.sin(ph))[:, None] * bt + np.sqrt(1 - u1)[:, None] * pn
            res = S['sc'].run((px + pn * EPS).astype(np.float32), d.astype(np.float32), output=1)
            prim = res['primID']; ok = (prim >= 0)
            ok[ok] &= ~S['glow'][prim[ok]]                      # the lamps themselves are counted by direct()
            if not ok.any(): break
            alive = alive[ok]; prim = prim[ok]; hx = (px[ok] + d[ok] * res['tfar'][ok, None]).astype(np.float64); hn = S['n'][prim].astype(np.float64)
            flip = np.einsum('ij,ij->i', hn, d[ok]) > 0; hn[flip] *= -1
            thr = thr[ok] * S['col'][prim]; px, pn = hx, hn
            E[alive] += np.minimum(thr * direct(S, px, pn, rng, [int(rng.integers(len(S['lamps']))), int(rng.integers(len(S['lamps'])))]), CLAMP)
        out += E
    return (out / passes).astype(np.float32)

def sheet_points(name, shrink, S_cam):
    j = json.load(open(os.path.join(src, f'room_{name}.json'))); r = j['rays']; W, H = j['w'] // shrink, j['h'] // shrink
    tl, tr, bl, dr = (np.array(r[k], np.float64) for k in ('topLeft', 'topRight', 'bottomLeft', 'dir'))
    uu, vv = np.meshgrid((np.arange(W) + 0.5) / W, (np.arange(H) + 0.5) / H)
    o = tl + uu[..., None] * (tr - tl) + vv[..., None] * (bl - tl); o = o.reshape(-1, 3); d = np.tile(dr, (len(o), 1))
    res = S_cam['sc'].run(o.astype(np.float32), d.astype(np.float32), output=1); prim = res['primID']; ok = prim >= 0
    x = o + d * res['tfar'][:, None]; n = S_cam['n'][np.maximum(prim, 0)].astype(np.float64); n[np.einsum('ij,ij->i', n, d) > 0] *= -1
    return W, H, x, n, ok, S_cam['glow'][np.maximum(prim, 0)] & ok

meshes = room['meshes']; S = build(meshes); S_noprops = build([m for m in meshes if not m['prop']])
lin = lambda a: np.where(a <= 0.04045, a / 12.92, ((a + 0.055) / 1.055) ** 2.4)
srgb = lambda a: np.where(a <= 0.0031308, a * 12.92, 1.055 * np.clip(a, 0, None) ** (1 / 2.4) - 0.055)
light = {}
for name in SHEETS:
    keep = os.path.join(src, f'light_{name}.npz')
    if os.environ.get('REUSE') and os.path.exists(keep):      # REUSE=1: only the levelling below is redone
        z = np.load(keep); light[name] = (z['E'], z['glow']); continue
    cam = S_noprops if name == 'floor' else S
    W, H, x, n, ok, glow = sheet_points(name, 1, cam)
    E = np.zeros((len(x), 3), np.float32); E[ok] = straight(S, x[ok], n[ok], PASSES, 1); E = ndimage.gaussian_filter(ndimage.median_filter(E.reshape(H, W, 3), (5, 5, 1)), (1.0, 1.0, 0))   # takes the grain out of the light; the paint stays sharp
    w, h, x2, n2, ok2, _ = sheet_points(name, SOFT, cam)
    B = np.zeros((len(x2), 3), np.float32); B[ok2] = bounced(S, x2[ok2], n2[ok2], SOFT_PASSES, 2); B = ndimage.gaussian_filter(ndimage.median_filter(B.reshape(h, w, 3), (3, 3, 1)), (1.5, 1.5, 0))
    E += np.stack([np.asarray(Image.fromarray(B[..., c]).resize((W, H), Image.BICUBIC)) for c in range(3)], -1)
    light[name] = (E, glow.reshape(H, W)); np.savez_compressed(keep, E=E, glow=glow.reshape(H, W)); print(name, W, H, 'mean light', E.mean().round(4), flush=True)
# level: the floor comes out about as bright overall as it did under the old painted lamps
k = LEVEL / np.mean(light['floor'][0])
for name, (E, glow) in light.items():
    a = Image.open(os.path.join(src, f'a_{name}.png')).convert('RGB'); A = lin(np.asarray(a, np.float32) / 255)
    Ef = np.stack([np.asarray(Image.fromarray(E[..., c] * k).resize(a.size, Image.BILINEAR)) for c in range(3)], -1)
    gl = np.asarray(Image.fromarray(glow.astype(np.float32)).resize(a.size, Image.BILINEAR))[..., None]
    out = 1 - np.exp(-1.15 * A * Ef)                       # a soft shoulder, so the walls next to the tubes do not burn out
    out = out * (1 - gl) + A * gl
    Image.fromarray((np.clip(srgb(out), 0, 1) * 255 + 0.5).astype(np.uint8)).save(os.path.join(src, f'g_{name}.png'))
print('lit', len(light), 'pictures')

if len(sys.argv) > 2 and not (os.environ.get('REUSE') and os.path.exists(os.path.join(src, 'g_shadow.png'))):
    # the truck's contact shadow: the floor's light with the truck parked on it, over the light without
    d = open(sys.argv[2], 'rb').read(); jl = struct.unpack('<I', d[12:16])[0]; gj = json.loads(d[20:20 + jl]); bn = d[28 + jl:]
    par = {c: i for i, nd in enumerate(gj['nodes']) for c in nd.get('children', [])}
    P, I, o = [], [], 0
    for i, nd in enumerate(gj['nodes']):
        if 'mesh' not in nd: continue
        t = np.zeros(3); q = i
        while q is not None: t += np.array(gj['nodes'][q].get('translation', [0, 0, 0])); q = par.get(q)
        for p in gj['meshes'][nd['mesh']]['primitives']:
            def acc(a):
                a = gj['accessors'][a]; v = gj['bufferViews'][a['bufferView']]; dt = {5123: '<u2', 5125: '<u4', 5126: '<f4'}[a['componentType']]; nc = {'SCALAR': 1, 'VEC3': 3}[a['type']]
                return np.frombuffer(bn, dt, a['count'] * nc, v.get('byteOffset', 0) + a.get('byteOffset', 0)).reshape(-1, nc)
            pos = acc(p['attributes']['POSITION']) + t; P.append(pos); I.append(acc(p['indices']).reshape(-1, 3).astype(np.int64) + o); o += len(pos)
    P, I = np.concatenate(P), np.concatenate(I)
    s = 4.5 / (P[:, 0].max() - P[:, 0].min()); cx = (P[:, 0].max() + P[:, 0].min()) / 2
    T = np.stack([-P[:, 2] * s, (P[:, 1] - P[:, 1].min()) * s, (P[:, 0] - cx) * s], 1)          # the app parks it nose to +z, 4.5 m long
    St = build(meshes, (T, I))
    W, H, HX, HZ = 128, 240, 2.0, 3.75
    xx, zz = np.meshgrid((np.arange(W) + 0.5) / W * 2 * HX - HX, HZ - (np.arange(H) + 0.5) / H * 2 * HZ)
    x = np.stack([xx, np.full_like(xx, 0.0), zz], -1).reshape(-1, 3); n = np.tile([0.0, 1.0, 0.0], (len(x), 1))
    e1 = (straight(St, x, n, 96, 5) + bounced(St, x, n, 96, 6)).mean(1); e0 = (straight(S, x, n, 96, 5) + bounced(S, x, n, 96, 6)).mean(1)
    a = np.clip(1 - e1 / np.maximum(e0, 1e-6), 0, 1).reshape(H, W); a = ndimage.gaussian_filter(ndimage.median_filter(a, 3), 1.2); a = np.clip((a - 0.04) / 0.96, 0, 1)
    edge = np.minimum.reduce([np.arange(W)[None, :] + 0.0 * a, (W - 1 - np.arange(W))[None, :] + 0.0 * a, np.arange(H)[:, None] + 0.0 * a, (H - 1 - np.arange(H))[:, None] + 0.0 * a])
    a = a * np.clip(edge / 12, 0, 1) * 0.92
    im = Image.new('RGBA', (W, H), (0, 0, 0, 0)); im.putalpha(Image.fromarray((a * 255).astype(np.uint8))); im.save(os.path.join(src, 'g_shadow.png'))
    print('truck shadow painted, darkest', a.max().round(2))
