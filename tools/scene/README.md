# Drive scene art

The garage and highway are flat painted sheets (see `core/.../DriveArt.java` for where each one sits).
The paintings are baked offline, so the app draws them unlit with no post-processing.

1. `npm i three playwright` here (or link an existing `node_modules`).
2. `java -cp <core classes> com.strickland.jeepdash.core.DriveArt > sheets.json` (layout for `preview.html`).
3. `OUT=out node bake.js` renders every sheet from `bake.html` into `out/` as PNG
   (highway sheets come in four blur lengths, `_0` to `_3`).
4. Garage light, ray-traced (optional but it is what the app ships with): `PASS=albedo OUT=out node bake.js g_` paints
   the garage unlit and writes the room's shape, then `python3 gi.py out [truck.glb]` (needs `pip install embreex`)
   follows the light from the tubes and the window round the room and rewrites `g_*.png` with it: soft shadows under
   the benches, light spilling on the walls and floor, darker corners. Given a truck GLB it also paints `g_shadow.png`,
   the truck's own contact shadow (only the shadow picture goes in the repo, never the model). About 6 minutes.
5. `python3 pack.py out` converts them to WebP in `app/src/main/assets/scene/drive` and paints the skies (one per
   time of day, from `looks.json`) and the blob shadow (used on the highway).
6. Lighting maps for the truck's reflections, made from the pictures above: `java -cp <core classes> ...core.DayLight >
   looks.json`, then `python3 env.py <cmgen> [folder for .hdr]` writes `garage_ibl.ktx` and one `highway_<look>_ibl.ktx`
   per look (cmgen from the app's Filament version).
7. The truck's reflection in the garage floor: render `preview.html?where=1&truck=<glb>&env=<garage.hdr>&mirror=1`, save
   `window.PNG` as mirror.png, then `python3 gloss.py mirror.png` (only the picture goes in the repo, never the model).
8. `preview.html` shows the sheets laid out as the app does, with any truck GLB you point it at (add `look=night`,
   `env=<hdr>`, `lamps=2&tail=0.9` to see a time of day with its reflections and lamps).

Materials: `tools/materials/scenery.mat`, compiled with `matc` from the Filament release that matches the app.
Lighting maps: `tools/make_ibl.py` (garage and highway).

## Map ground proof

`GroundProof.java` checks the Map ground sums (`core/.../GroundPatch.java`) on real data from a desktop. It builds the
square the tablet would build for downtown West Palm Beach (26.7145, -80.0535, or a place you give it) from the real
AWS Terrarium terrain tiles: the heights and mesh from zoom 12 (what the tablet stores), compared with the zoom 15
terrain; and a picture stitched tile by tile with the same tile placement the tablet uses for satellite tiles (the
USGS imagery cannot be fetched from a build machine, so it stitches the zoom 15 terrain tiles painted by height: the
street grid shows), with a sample line and dots baked on like the route and breadcrumb. It writes `ground.png`
(north up, a red box the size of the truck in the middle) and prints the height summary and timings.

    javac -d /tmp/core $(find core/src/main -name '*.java')
    javac -cp /tmp/core -d /tmp/proof tools/scene/GroundProof.java
    java -Djava.awt.headless=true -cp /tmp/core:/tmp/proof GroundProof out [lat lon]
