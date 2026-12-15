#!/usr/bin/env python3
"""
Fits the pixel -> longitude/latitude transform for corbett_trace.py from ground control points on the FWC Corbett map, using Overture Maps
(anonymous S3 parquet, release below) for the real positions of the canal, road and rail lines. Needs pyarrow and shapely and network access to
s3://overturemaps-us-west-2. Prints the six affine numbers to paste into FIT in corbett_trace.py, and the residuals.

  python3 tools/corbett_fit.py [overture_cache.json]

Control data (pixels are read off the 594 px wide original; redo them for a higher resolution map):
  point GCPs   Indiantown Rd / SR 710 corner, Seminole Pratt Whitney Rd / Northlake Blvd corner, M-O canal / L-8 canal corner
  line GCPs    points along the L-8 canal and along Seminole Pratt Whitney Rd (distance to the real line is minimised)
"""
import json
import os
import sys

import numpy as np
from shapely.geometry import Point, shape
from shapely.ops import unary_union

K = np.array([99300.0, 110700.0])
O = np.array([-80.35, 26.88])
BOX = (-80.60, 26.74, -80.22, 26.98)
RELEASE = "overturemaps-us-west-2/release/2026-11-18.0/"

POINT_GCPS = [((365, 44), (-80.3519, 26.9432), 150), ((499.5, 334), (-80.2936, 26.8119), 80), ((207, 336), (-80.4313, 26.8119), 120)]
L8_PX = [(94, 241), (120, 265), (150, 292), (180, 318), (207, 336), (235, 366), (265, 395), (290, 425), (312, 450)]
SPW_PX = [(499.5, 334), (500, 300), (500.5, 265)]


def fetch(cache):
    if os.path.exists(cache): return json.load(open(cache))
    import pyarrow.compute as pc, pyarrow.dataset as ds, pyarrow.fs as fs
    from shapely import wkb
    s3 = fs.S3FileSystem(anonymous=True, region="us-west-2")
    out = {}
    for key, (theme, typ, cols) in {"seg": ("transportation", "segment", ["geometry", "class", "subtype", "names"]),
                                     "water": ("base", "water", ["geometry", "class", "subtype", "names"])}.items():
        d = ds.dataset(RELEASE + "theme=%s/type=%s/" % (theme, typ), filesystem=s3, format="parquet")
        flt = (pc.field("bbox", "xmin") < BOX[2]) & (pc.field("bbox", "xmax") > BOX[0]) & (pc.field("bbox", "ymin") < BOX[3]) & (pc.field("bbox", "ymax") > BOX[1])
        out[key] = [{"g": wkb.loads(r["geometry"]).__geo_interface__, "class": r.get("class"), "sub": r.get("subtype"),
                     "name": (r["names"] or {}).get("primary") if r.get("names") else None} for r in d.to_table(columns=cols, filter=flt).to_pylist()]
    json.dump(out, open(cache, "w"))
    return out


def main():
    o = fetch(sys.argv[1] if len(sys.argv) > 1 else "/tmp/overture_corbett.json")
    l8 = [shape(s["g"]) for s in o["water"] if s["name"] == "L-8"][0]
    spw = unary_union([shape(s["g"]) for s in o["seg"] if s["name"] == "Seminole Pratt Whitney Road"])

    def ap(p, x, y):
        return (np.array([x, y, 1.0]) @ np.array(p).reshape(3, 2)) / K + O

    def res(p):
        r = []
        for px, ll, s in POINT_GCPS: r += list((ap(p, *px) - np.array(ll)) * K / s)
        r += [Point(ap(p, *q)).distance(l8) * 105000 / 60 for q in L8_PX]
        r += [Point(ap(p, *q)).distance(spw) * 105000 / 40 for q in SPW_PX]
        return np.array(r)

    p = np.array([46.0, 0.0, 0.0, -49.0, -17000.0, 9000.0])
    for _ in range(80):   # Gauss-Newton
        r = res(p)
        J = np.zeros((len(r), 6))
        for i in range(6):
            d = np.zeros(6); d[i] = 1e-3 * (max(1, abs(p[i])) if i < 4 else 100)
            J[:, i] = (res(p + d) - r) / d[i]
        p = p + np.linalg.lstsq(J.T @ J + 1e-6 * np.eye(6), -J.T @ r, rcond=None)[0]
    print("FIT =", p.tolist())
    for px, ll, s in POINT_GCPS: print("point residual m", np.round((ap(p, *px) - np.array(ll)) * K))
    print("L-8 distance m", [round(Point(ap(p, *q)).distance(l8) * 105000) for q in L8_PX])
    print("Seminole Pratt Whitney distance m", [round(Point(ap(p, *q)).distance(spw) * 105000) for q in SPW_PX])


if __name__ == "__main__":
    main()
