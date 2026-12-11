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
5. `python3 pack.py out` converts them to WebP in `app/src/main/assets/scene/drive` and paints the sky and
   the blob shadow (used on the highway).
6. `preview.html` shows the sheets laid out as the app does, with any truck GLB you point it at.

Materials: `tools/materials/scenery.mat`, compiled with `matc` from the Filament release that matches the app.
Lighting maps: `tools/make_ibl.py` (garage and highway).
