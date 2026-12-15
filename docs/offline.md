# Offline audit

Dan's preference (not a hard rule): do one-time downloads once, then run with no Wi-Fi or data. Everything the car side does (dongle
over Bluetooth, gauges, codes, logs, sound, visualizer, maintenance) needs no network. This lists every place the app touches the network
and what happens with no connection. Home and Jeep Center > System have **Download everything for offline** (`app/OfflineAll`) and an
"Offline ready" status line (`core/OfflineStatus`).

| Use | Where | Needs network for | Offline |
|---|---|---|---|
| Update check | `UpdateChecker` (api.github.com, on dash start, menu > Check for update) | finding a newer build | Fails quietly (6 s timeout, no message unless asked by hand: then "couldn't check"). Nothing queued; it runs again next dash start. |
| Auto-share of logs | `DriveShare` (Google Drive folder through the system picker; Wi-Fi only by default) | copying finished logs to Drive | Logs stay in Downloads/JeepDash. A log is marked sent only after the copy finished, so none is lost. Status says "Waiting for Wi-Fi". `DriveShare.watchNetwork` (started in `DashApp`) retries when a network comes back (at most every 30 s) and a run is also tried whenever a log finishes. |
| Service manual text | `DownloadService` (job `CharmJobs.PagesJob`) / `CharmNet` / `OfflineStore` (charm.li) | one-time download (about 6,000 pages) | Resumable; keeps going with the app closed (foreground notification, wake and Wi-Fi locks); waits for Wi-Fi by itself, backs off on 429, keeps its place. Once downloaded the manual works fully offline. |
| Manual diagrams | same service, "Get all diagrams"; also fetched one page at a time when a page opens and is online | one-time download | A page without its diagrams shows a muted placeholder offline; opening it online later fills them in. |
| Manual topic list | `ManualStore.fetchTopics` (one charm.li page, on tap) | the topic list for the Contents view | Tap fails with a message; the saved list is used. |
| Manual PDFs | picked from the tablet's storage | nothing | Offline always. |
| MilkDrop preset pack and textures | `MilkDrop.downloadPack` / `downloadPackBlocking` (codeload.github.com) | one-time download | 50 starter presets ship in the app and always work; the button says "Download failed" and can be pressed again. |
| Map tiles and style | Jeep Center > Map tab (`MapKit`, `MapSurface`, `OfflineAreas`; OpenFreeMap) | the map picture where no area is saved; saving an area (Download area, Wi-Fi checked) | Saved areas draw with no connection; outside them the map is blank but the position, trail and drives still draw. Areas are picked by the owner (lasso or rectangle), so "Download everything" does not run them: Home's status line points to the Map tab (`OfflineAll.mapHook` is there if a bulk call is added). |
| Map downloads (public land, FWC wildlife areas, contours) | Jeep Center > Map tab (`MapJob`, `PublicLand`, `FwcStore`, `ContourStore`; USGS PAD-US, gis.myfwc.com, AWS Terrain Tiles) | one-time per area, as layers of its download in the shared download service (foreground, keeps going with the screen off); Wi-Fi checked | Public land, FWC boundaries and entrances and contour lines are stored per area and draw with no connection. A failed layer shows its reason and Retry runs it again. Events are logged with tag MAPDL. |
| County aerials, Florida Trail, wetlands, water lines, FWC area info | Jeep Center > Map tab (`CountyAerial`, `MapJob`, `ExtraStore`, `AreaInfoStore`; gis.pbcgov.org ImageServer, fs.usda.gov KMZ, USFWS NWI, USGS NHD, myfwc.com) | one-time per area, as layers of its download in the shared service; Wi-Fi only; the county's server gets at most 2 requests at once | County photos are MapLibre tiles stored with the area (zoom set by area size); the trail, wetlands, water lines and the FWC pages (text and brochure PDF, with the download date) are files stored per area and read with no connection. A failed layer shows its reason and Retry runs it again. Events are logged with tag MAPDL. |
| Routing data | Jeep Center > Map tab > Download area > ROUTING DATA (`RouteData`; brouter.de segment files and its tag table) | one-time download per 5 by 5 degree square (a few hundred MB each), as a layer of an area's download or by the button, in the shared download service; Wi-Fi checked | Routes, re-routes, turn banners and street names (from the saved map tiles) all work with no connection once the file is there. Without it, Route here says the data is missing and offers the button; Route back needs no data at all. A stopped download resumes. |
| Spoken turns | `NavSpeaker` (Android text-to-speech) | nothing when an offline voice is installed | With no offline voice the app says so once; the turn banner still shows every turn. |
| Map ground (Holo Drive scene) | `GroundData`, `scene/MapGround` | nothing: reads the satellite, terrain and map tiles already in MapLibre's offline database | Works offline; with nothing stored for the spot it shows the garage and highway and says "Map ground: no offline imagery here". |
| Tablet GPS (speed check, sunset for Auto brightness) | `LocationManager` | nothing: satellites, no data | Works offline. |
| Everything else | Bluetooth dongle, Kenwood stereo link, sound engine, visualizer, logs | nothing | Works offline. |

## "Download everything for offline"
Runs, in order and only for what is still missing: manual text, manual diagrams (Jeep), the MilkDrop pack, the map hook (none today). Progress shows
on Home's status line and in Jeep Center > System. With no connection it waits and carries on when one is back; a failure stops with a
message and the next press resumes (every step keeps what it got). The status line reads "Offline ready: ..." when nothing is missing.
Mobile data: the manual service keeps its Wi-Fi-only rule; the MilkDrop pack (tens of MB) uses whatever connection is up.

- Butler voice model (optional, Map tab > Voice): one 80 MB download of vits-piper-en_GB-vctk-medium.tar.bz2 from github.com/k2-fsa/sherpa-onnx releases, Wi-Fi only, on the shared download service (`ButlerJob`). After that the voice runs with no connection.
