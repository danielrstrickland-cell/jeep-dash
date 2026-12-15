# BRouter routing core (vendored)

Offline routing for the Map tab. Source: https://github.com/abrensch/brouter, release tag `v1.7.9`
(commit `5f39887e5efa2327daad3594623dfd08bc9d36c7`), MIT license (see `LICENSE` in this folder, kept as upstream wrote it).

What is here: the `src/main/java` trees of five upstream modules, copied unchanged into one source folder:
`brouter-util`, `brouter-codec`, `brouter-expressions`, `brouter-mapaccess`, `brouter-core` (packages `btools.util`,
`btools.codec`, `btools.expressions`, `btools.mapaccess`, `btools.router`). Not here: the map creator, the server and
BRouter's own Android app. Nothing in these files is edited; the app talks to them through `routing/` (`BRouterEngine`, and
`btools.router.TrackReader`, which sits in BRouter's package only to read the turn hints).

To update: check out the new tag, copy the same five `src/main/java` trees over `src/main/java` here, copy
`misc/profiles2/lookups.dat` to `app/src/main/assets/route/lookups.dat`, and run `gradle :routing:runRoutingTests`.

Data: the routing segment files (`*.rd5`) are downloaded by the app from https://brouter.de/brouter/segments4/ and are
OpenStreetMap data (ODbL, © OpenStreetMap contributors). The two small files under `routing/src/test/data/segments` were built
from BRouter's own test extract (`brouter-map-creator/src/test/resources/dreieich.pbf`, a piece of Dreieich, Germany) with
BRouter's map creator at the same tag, and are used only by the routing tests.
