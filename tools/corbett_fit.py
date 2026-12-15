#!/usr/bin/env python3
"""
Fits the pixel -> longitude/latitude transform for corbett_trace.py from ground control points on the FWC Corbett map, using Overture Maps
(anonymous S3 parquet, release below) for the real positions of the canal, road, rail and county lines. Needs pyarrow and shapely and network
access to s3://overturemaps-us-west-2. Prints the six affine numbers to paste into FIT in corbett_trace.py, and the residuals.

  python3 tools/corbett_fit.py [overture_cache.json]

The pixels are read off the 1056 x 816 map (the owner's PDF, its embedded JPEG rotated 90 degrees counter-clockwise so north is up). Controls:
  point GCPs   Indiantown Rd / SR 710 (Bee Line) junction, Seminole Pratt Whitney Rd / Northlake Blvd junction
               (the M-O canal is not in Overture, so it is no longer a control; the old fit assumed it ran at Northlake Blvd's latitude)
  line GCPs    21 points along the L-8 canal, 8 along Seminole Pratt Whitney Rd, 5 along the Palm Beach / Martin county line, 4 along SR 710 / the
               Seaboard Coastline railroad (distance to the real line is minimised)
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

# (pixel, (lon, lat), sigma in metres)
POINT_GCPS = [((654, 81), (-80.3519, 26.9432), 60), ((889, 610), (-80.2936, 26.8119), 60)]
L8_PX = [(175.3, 435.5), (193.3, 453.1), (211.7, 470.5), (229.3, 486.7), (248.0, 504.4), (266.8, 521.3), (285.5, 537.0), (304.4, 553.1), (324.0, 569.9),
         (342.4, 585.8), (360.7, 603.4), (378.7, 620.9), (396.8, 637.9), (414.8, 655.5), (433.3, 673.2), (451.2, 690.5), (468.7, 707.0),
         (486.7, 725.0), (504.5, 742.5), (521.9, 761.4), (537.8, 780.3)]
SPW_PX = [(888.5, y) for y in (480, 520, 560, 600, 640, 660, 680, 700)]
COUNTY_PX = [(0, 36), (60, 35), (180, 31), (300, 28), (360, 26)]
BEE_PX = [(700, 112), (760, 153), (820, 194), (880, 235)]


def fetch(cache):
    out = json.load(open(cache)) if os.path.exists(cache) else {}
    if "seg" in out and "water" in out and "div" in out: return out
    import pyarrow.compute as pc, pyarrow.dataset as ds, pyarrow.fs as fs
    from shapely import wkb
    s3 = fs.S3FileSystem(anonymous=True, region="us-west-2")
    flt = (pc.field("bbox", "xmin") < BOX[2]) & (pc.field("bbox", "xmax") > BOX[0]) & (pc.field("bbox", "ymin") < BOX[3]) & (pc.field("bbox", "ymax") > BOX[1])
    for key, (theme, typ, cols) in {"seg": ("transportation", "segment", ["geometry", "class", "subtype", "names"]),
                                     "water": ("base", "water", ["geometry", "class", "subtype", "names"]),
                                     "div": ("divisions", "division_boundary", ["geometry", "class", "subtype"])}.items():
        if key in out: continue
        d = ds.dataset(RELEASE + "theme=%s/type=%s/" % (theme, typ), filesystem=s3, format="parquet")
        out[key] = [{"g": wkb.loads(r["geometry"]).__geo_interface__, "class": r.get("class"), "sub": r.get("subtype"),
                     "name": (r["names"] or {}).get("primary") if r.get("names") else None} for r in d.to_table(columns=cols, filter=flt).to_pylist()]
    json.dump(out, open(cache, "w"))
    return out


def main():
    o = fetch(sys.argv[1] if len(sys.argv) > 1 else "/tmp/overture_corbett.json")
    l8 = [shape(s["g"]) for s in o["water"] if s["name"] == "L-8"][0]
    spw = unary_union([shape(s["g"]) for s in o["seg"] if s["name"] == "Seminole Pratt Whitney Road"])
    county = unary_union([shape(s["g"]) for s in o["div"] if s["sub"] == "county"])
    bee = unary_union([shape(s["g"]) for s in o["seg"] if s["name"] == "Bee Line Highway"])
    lines = [(L8_PX, l8, 40), (SPW_PX, spw, 40), (COUNTY_PX, county, 80), (BEE_PX, bee, 60)]   # pixels, real line, sigma in metres

    def ap(p, x, y):
        return (np.array([x, y, 1.0]) @ np.array(p).reshape(3, 2)) / K + O

    def res(p):
        r = []
        for px, ll, s in POINT_GCPS: r += list((ap(p, *px) - np.array(ll)) * K / s)
        for pts, g, s in lines: r += [Point(ap(p, *q)).distance(g) * 105000 / s for q in pts]
        return np.array(r)

    p = np.array([46.1 / 1.7778, -0.2286 / 1.7778, -0.763 / 1.7778, -49.19 / 1.7778, -17147.0, 9077.0])
    for _ in range(80):   # Gauss-Newton
        r = res(p)
        J = np.zeros((len(r), 6))
        for i in range(6):
            d = np.zeros(6); d[i] = 1e-3 * (max(1, abs(p[i])) if i < 4 else 100)
            J[:, i] = (res(p + d) - r) / d[i]
        p = p + np.linalg.lstsq(J.T @ J + 1e-6 * np.eye(6), -J.T @ r, rcond=None)[0]
    print("FIT =", p.tolist())
    mo = ap(p, 373, 597)
    print("M-O canal / L-8 corner (not a control) lands at lon %.5f lat %.5f, %.0f m north of Northlake Blvd's latitude" % (mo[0], mo[1], (mo[1] - 26.8119) * 110700))
    for px, ll, s in POINT_GCPS: print("point residual m (east, north)", px, np.round((ap(p, *px) - np.array(ll)) * K))
    for name, (pts, g, s) in zip(("L-8 canal", "Seminole Pratt Whitney Rd", "county line", "Bee Line / SR 710"), lines):
        d = [Point(ap(p, *q)).distance(g) * 105000 for q in pts]
        print(name, "distance m", [round(v) for v in d], "rms", round(float(np.sqrt(np.mean(np.square(d)))), 1))


if __name__ == "__main__":
    main()
