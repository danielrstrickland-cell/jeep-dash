# Offline audit

Dan's preference (not a hard rule): do one-time downloads once, then run with no Wi-Fi or data. Everything the car side does (dongle
over Bluetooth, gauges, codes, logs, sound, visualizer, maintenance) needs no network. This lists every place the app touches the network
and what happens with no connection. Home and Jeep Center > System have **Download everything for offline** (`app/OfflineAll`) and an
"Offline ready" status line (`core/OfflineStatus`).

| Use | Where | Needs network for | Offline |
|---|---|---|---|
| Update check | `UpdateChecker` (api.github.com, on dash start, menu > Check for update) | finding a newer build | Fails quietly (6 s timeout, no message unless asked by hand: then "couldn't check"). Nothing queued; it runs again next dash start. |
| Auto-share of logs | `DriveShare` (Google Drive folder through the system picker; Wi-Fi only by default) | copying finished logs to Drive | Logs stay in Downloads/JeepDash. A log is marked sent only after the copy finished, so none is lost. Status says "Waiting for Wi-Fi". `DriveShare.watchNetwork` (started in `DashApp`) retries when a network comes back (at most every 30 s) and a run is also tried whenever a log finishes. |
| Service manual text | `CharmDownloadService` / `CharmNet` / `OfflineStore` (charm.li) | one-time download (about 6,000 pages) | Resumable; waits for Wi-Fi by itself, backs off on 429, keeps its place. Once downloaded the manual works fully offline. |
| Manual diagrams | same service, "Get all diagrams"; also fetched one page at a time when a page opens and is online | one-time download | A page without its diagrams shows a muted placeholder offline; opening it online later fills them in. |
| Manual topic list | `ManualStore.fetchTopics` (one charm.li page, on tap) | the topic list for the Contents view | Tap fails with a message; the saved list is used. |
| Manual PDFs | picked from the tablet's storage | nothing | Offline always. |
| MilkDrop preset pack and textures | `MilkDrop.downloadPack` / `downloadPackBlocking` (codeload.github.com) | one-time download | 50 starter presets ship in the app and always work; the button says "Download failed" and can be pressed again. |
| Map and routing | the GPS map thread (not on main when this was written) | offline map and routing data | Hook: `OfflineAll.mapHook` (`available`, `downloaded`, `download`). Home's Map tile appears when a `MapActivity` class exists. Until then it is listed as "no map screen yet" and skipped. |
| Tablet GPS (speed check, sunset for Auto brightness) | `LocationManager` | nothing: satellites, no data | Works offline. |
| Everything else | Bluetooth dongle, Kenwood stereo link, sound engine, visualizer, logs | nothing | Works offline. |

## "Download everything for offline"
Runs, in order and only for what is still missing: manual text, manual diagrams (Jeep), the MilkDrop pack, the map hook. Progress shows
on Home's status line and in Jeep Center > System. With no connection it waits and carries on when one is back; a failure stops with a
message and the next press resumes (every step keeps what it got). The status line reads "Offline ready: ..." when nothing is missing.
Mobile data: the manual service keeps its Wi-Fi-only rule; the MilkDrop pack (tens of MB) uses whatever connection is up.
