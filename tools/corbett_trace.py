#!/usr/bin/env python3
"""
Traces the FWC "J.W. Corbett Wildlife Management Area" hunting map (a ~600x470 px JPG) into GeoJSON for the app's "Corbett (FWC map)" overlay.

No GIS data exists for this (checked: FWC Open_Data and WMA_Amenities services hold only WMA boundaries and entrances, no roads, trails, campsites or
hunt zones), so every feature below was read by eye off the map image, in the image's own pixel coordinates (x right, y down), and turned into
longitude/latitude with an affine fit made from ground control points (see corbett_fit.py: L-8 canal, Seminole Pratt Whitney Rd, Northlake Blvd,
the M-O canal and the Indiantown Rd / SR 710 corner, all from Overture Maps). Rough by nature: about 150-300 m.

Redo with a better map: set PX_SCALE to (new width / 594), replace the pixel data below with points read off the bigger image (or keep them, they
are scaled), refit with corbett_fit.py, then
    python3 tools/corbett_trace.py > app/src/main/assets/map/corbett_fwc.geojson
Nothing here reads the image, and the image itself is not in the repository.
"""
import json
import sys

PX_SCALE = 1.0   # pixels in the map you traced divided by pixels of the 594 px wide original

# Affine fit, pixel -> metres east/north of (-80.35, 26.88) at 99300 / 110700 m per degree: [a, b, c, d, e, f] with
# east = a*x + c*y + e, north = b*x + d*y + f   (written by corbett_fit.py)
FIT = [46.109108655287464, -0.22855973516136197, -0.7629797461293137, -49.19268221910605, -17147.125848399377, 9077.479039010379]
ORIGIN = (-80.35, 26.88)
M_PER_DEG = (99300.0, 110700.0)


def ll(x, y):
    x, y = x / PX_SCALE, y / PX_SCALE
    e = FIT[0] * x + FIT[2] * y + FIT[4]
    n = FIT[1] * x + FIT[3] * y + FIT[5]
    return [round(ORIGIN[0] + e / M_PER_DEG[0], 5), round(ORIGIN[1] + n / M_PER_DEG[1], 5)]


def line(pts): return {"type": "LineString", "coordinates": [ll(*p) for p in pts]}
def point(p): return {"type": "Point", "coordinates": ll(*p)}
def poly(pts): return {"type": "Polygon", "coordinates": [[ll(*p) for p in pts + [pts[0]]]]}


FEATURES = []
def add(geom, **props): FEATURES.append({"type": "Feature", "properties": props, "geometry": geom})


# ---------------- numbered roads and trails (route number, kind trail|unimproved|improved, parts) ----------------
ROUTES = [
    ("1", "trail", [[(137,31),(145,30),(155,28),(160,26),(167,25),(170,30),(177,33),(183,36),(190,42),(198,49),(205,54),(212,54),(222,52),(232,51),(240,50),(246,55),(248,62),(252,70),(258,75),(265,77),(275,80),(283,83),(290,84)]]),
    ("1", "unimproved", [[(300,12),(300,60),(302,100),(304,152)]]),   # beside the powerline
    ("2", "trail", [[(180,35),(178,40),(177,50),(181,58),(187,64),(192,70),(196,80),(198,87),(196,95),(190,103),(185,107),(180,108)],
                    [(146,100),(155,98),(163,99),(167,101),(173,106),(180,108),(187,106),(190,103)],
                    [(190,103),(200,106),(210,110),(218,112),(226,115),(232,120),(233,128),(238,136),(245,139),(252,139),(260,135),(267,129)]]),
    ("3", "trail", [[(137,19),(150,20),(172,20),(200,17),(220,15),(235,16),(245,16),(250,15),(260,15),(270,16),(280,14),(290,14),(300,13)],
                    [(137,19),(135,24),(137,30),(140,34),(143,40),(142,48),(141,52),(141,60),(140,66),(144,72),(146,80),(146,90),(145,100),(140,108),(136,112),(131,118),(125,124),(118,129),(112,137),(108,145),(107,152),(109,160),(110,168),(109,175),(115,178),(120,180),(125,185),(128,192),(131,198),(133,205),(133,215),(135,222),(142,229),(150,233),(158,238),(163,243),(168,250),(173,256),(178,260),(183,265),(188,272),(195,276),(200,280),(205,283),(210,288),(220,284),(228,282),(233,285)],
                    [(236,237),(224,242),(218,250),(212,257),(207,263),(200,263),(196,259),(192,257),(185,262),(180,264),(178,260)]]),
    ("4", "trail", [[(131,199),(140,194),(148,189),(152,190),(154,196),(153,203),(158,207),(165,208),(172,208),(180,210),(185,215),(190,222),(197,226),(205,230),(215,232),(224,236),(231,239),(236,237)]]),
    ("5", "trail", [[(143,283),(152,274),(160,264),(175,250),(185,243),(197,230)]]),     # along the Big Gopher Canal
    ("6", "improved", [[(207,336),(215,335),(230,335),(250,335),(275,333)]]),            # Indian Trails Road
    ("7", "trail", [[(367,280),(372,276),(377,270),(380,262),(387,259),(400,259),(408,257),(420,254),(435,251),(443,252),(450,258)],
                    [(408,258),(409,268),(410,276),(416,278),(422,279),(430,281)]]),
    ("8", "trail", [[(257,183),(265,190),(275,198),(283,201),(292,201),(300,205),(310,205),(318,204),(327,208),(330,214),(326,220),(320,223),(312,222),(308,222),(303,221),(297,221),(290,226),(284,231),(279,237),(272,243),(266,248),(258,251),(250,251)]]),
    ("9", "trail", [[(329,278),(330,286),(337,292),(345,295),(350,299),(355,306),(359,312),(362,311),(368,306),(373,302),(377,299)],
                    [(337,292),(328,295),(320,300),(313,307),(307,310),(300,310),(293,317),(285,325),(280,331)]]),
    ("10", "unimproved", [[(357,334),(380,334),(420,334),(455,333),(499,333)]]),        # along the M-O Canal
    ("11", "unimproved", [[(305,153),(322,163),(335,172),(353,183),(372,192),(390,203),(397,208),(416,220),(430,237),(442,252),(450,262),(462,278),(475,292),(487,308),(499,327)]]),   # the old railroad grade
    ("12", "unimproved", [[(500,247),(500,290),(500,332)]]),                             # inside the Seminole Pratt Whitney Rd boundary
    ("13", "trail", [[(267,152),(275,156),(283,158),(298,160),(305,165),(312,167),(320,166),(327,162),(331,148)]]),
    ("14", "trail", [[(331,148),(340,146),(380,146),(400,145),(420,144),(435,145),(440,148),(445,151),(460,150),(465,146),(470,144),(477,148),(485,150),(495,150),(503,148)]]),
    ("14", "unimproved", [[(492,140),(498,150),(503,160),(503,175),(503,195),(504,205),(505,230),(505,243)]]),
    ("15", "trail", [[(353,181),(365,183),(375,177),(385,175),(395,178),(402,182),(410,182),(420,181),(430,181),(440,180),(448,182),(458,182),(468,185),(472,180),(478,172),(483,165),(490,163),(497,164),(502,160)]]),
    ("16", "trail", [[(310,222),(310,230),(311,238),(309,245),(302,252),(299,258),(300,266),(305,271)]]),
    ("17", "trail", [[(180,108),(184,113),(187,120),(188,128),(185,135),(180,140),(178,143),(170,148),(160,150),(150,155),(145,159),(140,160),(135,158),(127,160),(120,162),(115,165),(113,170),(110,172)]]),
]
for n, kind, parts in ROUTES:
    for p in parts: add(line(p), t="route", n=n, k=kind)

# improved roads without a route number
for name, pts in [
    ("North Grade", [(356,51),(345,52),(335,55),(327,60),(320,66),(313,71),(309,78),(306,82),(300,85),(292,86),(290,85)]),
    ("Tomato Field Grade", [(233,285),(240,290),(247,293),(255,291),(257,290)]),
    ("Tomato Field Grade", [(253,259),(258,270),(259,280),(257,290),(256,297),(259,306),(262,315),(268,327),(275,333)]),
    ("Slumper's Grade", [(452,258),(445,266),(438,277),(430,287),(422,296),(418,303),(412,312),(406,320),(398,320),(392,322),(385,326),(380,328),(372,327),(362,325),(357,318)]),
]: add(line(pts), t="road", k="improved", name=name)

# paved roads and the railroad that bound the area
add(line([(310,3),(362,43),(420,85),(470,122),(511,146)]), t="paved", name="SR 710 (Seaboard Coastline Railroad beside it)")
add(line([(367,44),(392,44)]), t="paved", name="Indiantown Rd (SR 706)")
add(line([(500,334),(500,392)]), t="paved", name="Seminole Pratt Whitney Rd")
add(line([(500,340),(540,340)]), t="paved", name="Northlake Blvd")
add(line([(305,153),(322,163),(335,172),(353,183),(372,192),(390,203),(397,208),(416,220),(430,237),(442,252),(450,262),(462,278),(475,292),(487,308),(499,327)]), t="rail", name="Old railroad grade (route 11)")

# Florida Trail
add(line([(103,172),(110,178),(120,183),(128,192),(131,200),(135,208),(142,218),(150,229),(158,236),(165,244),(170,251),(175,257),(180,262),(185,264),(192,262),(198,258),(203,262),(207,264),(215,265),(222,262),(232,265),(240,268),(250,271),(258,275),(270,280),(280,282),(290,281),(298,280),(303,273),(310,271),(320,275),(325,278),(330,278),(340,275),(350,273),(355,274),(362,278),(367,280),(372,275),(376,268),(380,262),(385,258),(392,260),(398,258),(410,262),(420,255),(440,251),(455,255),(465,257),(477,252),(495,249),(500,247)]),
    t="ft", name="Florida Trail")

# canals
for name, pts in [
    ("South Grade Canal", [(297,78),(290,86),(280,95),(272,108),(268,120),(267,135),(268,150),(263,160),(260,170),(256,182),(255,190),(252,200),(250,212),(246,230)]),
    ("Main Canal", [(246,230),(240,245),(232,252),(222,265),(213,273),(205,280),(195,286),(180,292),(168,298)]),
    ("Big Gopher Canal", [(143,283),(152,274),(160,264),(175,250),(185,243),(197,230),(200,225)]),
    ("L-8 Canal", [(20,169),(95,241),(160,300),(208,340),(250,380),(300,428),(312,450)]),
    ("M-O Canal", [(207,337),(250,336),(311,335),(357,335),(420,335),(499,334)]),
    ("Game Canal", [(406,232),(417,227),(428,225),(435,223),(447,218),(460,215),(467,217),(480,222),(490,227),(497,235)]),
    ("C-18 Canal", [(492,140),(498,150),(503,160),(503,195),(505,230),(505,246)]),
]: add(line(pts), t="canal", name=name)

# campsites (the letter M is not on the map)
for n, p in [("A",(355,51)),("B",(313,71)),("C",(290,84.5)),("D",(267,129)),("E",(267,152)),("F",(256,182)),("G",(247,197)),("H",(251,207)),
             ("I",(246,235)),("J",(236,237)),("K",(249,251)),("L",(253,259)),("N",(259,306)),("O",(353,181)),("P",(431,282))]:
    add(point(p), t="camp", n=n)

# check stations, designated entrances, the education center
add(point((364,44)), t="check", name="Check station (north)")
add(point((497,246)), t="check", name="Check station (Seminole Pratt Whitney Rd)")
add(point((368,49)), t="entrance", name="Designated entrance (Indiantown Rd and SR 710)")
add(point((507,253)), t="entrance", name="Designated entrance (Seminole Pratt Whitney Rd)")
add(point((490,236)), t="site", name="Everglades Youth Conservation Center and Hungryland Boardwalk")

# zones: rifles, centerfire, burnsed (Roy R. Burnsed still hunt), bowman (Bruce Bowman archery still hunt), closed, dupuis
ZONES = [
    ("rifles", "No hunting with rifles", [(305,12),(362,44),(308,112),(268,112),(268,105),(292,95),(312,72),(335,55),(352,50),(320,22)]),
    ("rifles", "No hunting with rifles", [(270,146),(503,146),(503,160),(490,163),(483,165),(472,180),(458,182),(420,181),(388,176),(353,181),(335,172),(305,157),(280,153),(270,152)]),
    ("centerfire", "No hunting with centerfire rifles", [(357,334),(357,318),(362,325),(372,327),(380,328),(385,326),(392,322),(398,320),(406,320),(412,312),(418,303),(422,296),(430,287),(438,277),(445,266),(452,258),(500,255),(500,333)]),
    ("centerfire", "No hunting with centerfire rifles", [(362,337),(397,337),(397,352),(362,352)]),
    ("closed", "Closed to hunting", [(462,236),(470,228),(482,225),(497,228),(500,240),(500,256),(492,258),(485,252),(470,250),(462,245)]),
    ("bowman", "Bruce Bowman Archery Still Hunt Area", [(143,283),(160,263),(178,258),(190,262),(205,263),(215,265),(225,258),(235,248),(243,237),(250,240),(253,258),(258,270),(257,290),(258,305),(262,315),(270,332),(275,334),(207,336)]),
    ("bowman", "Bruce Bowman Archery Still Hunt Area", [(417,228),(428,225),(447,218),(460,215),(467,217),(480,222),(490,227),(490,235),(475,245),(465,250),(450,256),(440,244),(430,237)]),
    ("burnsed", "Roy R. Burnsed Still Hunt Area", [(207,337),(311,337),(312,448)]),
    ("dupuis", "John G. and Susan H. Dupuis Wildlife and Environmental Area (separate area, no public access across the Corbett boundary)", [(20,19),(105,17),(105,248),(95,241),(20,169)]),
]
for z, name, pts in ZONES: add(poly(pts), t="zone", z=z, name=name)

DOC = {"type": "FeatureCollection",
       "name": "Corbett (FWC map)",
       "note": "Traced from the FWC J.W. Corbett WMA map, approximate (about 150-300 m): not survey data. Check FWC's current map and regulations before you go.",
       "source": "Florida Fish and Wildlife Conservation Commission (FWC), J.W. Corbett Wildlife Management Area map",
       "features": FEATURES}

if __name__ == "__main__":
    json.dump(DOC, sys.stdout, separators=(",", ":"), ensure_ascii=False)
    sys.stdout.write("\n")
