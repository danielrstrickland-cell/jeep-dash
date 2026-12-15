# Code map: read this first

Jeep Dash is two modules. `core/` is plain Java with no Android: all the sums, protocols and rules, tested with `TestMain`
(`javac --release 17` the core sources, run `com.strickland.jeepdash.core.TestMain`). `app/` is the Android side: screens,
services and drawing, calling into core. Put logic in core with a test; keep app code thin. Package: `com.strickland.jeepdash`.

## Link to the car
- `app/LinkService` keeps the dongle connection alive, runs the read loop, feeds `LiveValues`, opens drive logs, MARK and engine-stopped captures, fuel and learning alerts.
- `core/DongleSession`, `XtoolFrame`, `Protocols`, `PollScheduler`, `PollRunner`: dongle frames and what to ask next (Jeep SCI line vs OBD2).
- `core/Catalog`, `Param`, `PorscheCatalog`, `KwpBlocks`, `KwpRunner`: what values exist and how each is decoded (Jeep and Cayenne).
- `core/Vehicle` (JEEP, PORSCHE, SILVERADO; ids, pref-key suffixes "", "_p", "_s", titles): which vehicle the app is set up for; `Catalog.vehicle()`, `Catalog.porsche()` (Cayenne only), `Catalog.silverado()`. Jeep-line-only things (fast refresh, stall watch, tests, timing pulled, Sound hub, tablet heat watch) test `Vehicle.JEEP`.
- `core/SilveradoCatalog` (J1979 mode 01 values in US units plus GM mode 22 extras flagged `unconfirmed`, never polled; `pollable()`), `SilveradoProtocol` (VPW header 68 6A F1, reply 48 6B 10, J1850 CRC-8, mode 01/03/04 messages, mode 22 layout in one place, `BAUD_FRAME`, saved `Link` (pref `silverado_link`), flexible `pidData`/`codesIn`), `SilveradoCodes`, `SilveradoFace` (Grid/List tiles, labels, figures, default layouts). `core/SilveradoProbe` ("Find truck link": tries the dongle's J1850 line codes read-only through a `Transport`, logs every frame; only what `Protocols.allowedProbe` lists), `core/SilveradoRunner` (the Poller on the saved setting). `core/GmScan` ("Scan GM values": mode 22 read-by-PID over the saved link, ranges 11xx 12xx 19xx 10xx 13xx 28xx, physical `6C 10 F1` header with `68 6A F1` fallback, log + CSV; only what `Protocols.allowedGmScan` lists), run by `LinkService.startGmScan/runGmScan` and `GmScanDialog`. `core/TruckTest` ("Full truck test": dongle info + `60 20` battery volts, link (saved or probe), supported PIDs, every PID x5 + 01/13/1c x2, mode 03 + mode 07 codes with names, then `GmScan`; RESULT block, gauge table, trace, GM CSV; only what `Protocols.allowedTruckTest` lists), run by `LinkService.startFullTest/runFullTest` and `TruckTestDialog`; `DashMenu.FULL_TEST` tops the Silverado Diagnostics items. `core/ObdCodeNames` (short SAE-generic names P0xxx/P2xxx plus a GM-only P1xxx table; used by `SilveradoCodes`, `KwpCodes` (generic only)). App side: `LinkService.startProbe/runProbe/savedLink` (the probe runs on the link thread), `TruckLinkDialog` (confirm, progress, share; offered when no setting is saved), log saved by `DriveLogStore.saveText`. Without a saved setting `LinkService.workLoop` shows "Silverado link: run Diagnostics > Find truck link" and does not connect.
- `core/SciCodes`, `SciCodeNames`, `KwpCodes`: trouble codes; the only car write is clearing codes.
- Jeep watches (reads only, fed once a second by `LinkService.watchJeep`, shown by `app/JeepAlerts` and the dash notice line): `core/OverheatGuard` (coolant 225F / climbing fast at idle), `core/ChargingCheck` (volts vs `charge_v`), `core/CodeHistory` (kept by `app/CodeHistoryStore`, shown in `CodesDialog`). `Catalog` `socket_v` (the dongle's `60 20`, read by `PollRunner.readSocketVolts` between engine reads, `Kind.READ_SOCKET`). No Jeep trans temp: F4 9b is the computer's estimate from coolant, not a sensor.
- Jeep release 2 (all reads): `core/Misfire` (SCI `2e`, `2f 01-08`; `Protocols.EXTRA_READS` is the exact list, sent at slow speed by `PollRunner.readExtra`, `Kind.READ_EXTRA`, one a second only while a misfire or Switches gauge is on screen), `Switches` (`1a 01`), `JeepPanels` (makes every panel gauge each second from `LiveValues`: converter via `Gears.converter`, charging via `ChargingCheck.state`, code count via `CodeHistory.seenSince`), `KeyOnCheck`, `JeepDriveReport` (Recorder, last ten drives, kept by `LinkService.saveDriveReport` in pref `drive_reports_j`, shown by `app/DriveReportActivity`). Panel gauges: `core/PanelData`, `Panels` (which ids are panels), `LiveValues.putPanel/panel`; drawn by `theme/PanelPainter` with each theme's own `Look` (hook at the top of each theme's `drawGauge`). Decode notes: `docs/sci-decode-2.md`.
- Jeep release 3 (all reads): `core/LearnedTrim` (F4 43 cell + ltft per cell, kept in pref `trim_cells_j`, heat strip `PanelData.Kind.HEAT` drawn by `PanelPainter.heat`; `rangeLabel` is the hook for rpm/MAP ranges), `IdleHealth` (F4 35 36, 37, 3e; notice line; idle values are read only at warm idle), `ParkedDrain` (socket volts every 5 min while the engine computer is silent, pref `parked_volts_j`; `PollRunner.setParked` sends nothing but `60 20`), `CrankTest` (rpm 1-400 or a volts dip; `PollRunner.setCranking` reads `60 20` between engine reads; result in pref `crank_last_j` and `JeepDriveReport`), `InjectorFlow` (duty and spec fuel flow; `FuelUse` keeps the calibrated flow). Timers are plain reads (`closed_loop_min` 4a, `since_start_min` 4b 4c). Wiring: `LinkService.watchRelease3` (1 Hz), `watchCrank` (10 Hz). Tests: `Release3Test`.
- `core/LiveValues`: latest value per id, with staleness. `core/PauseGate`, `app/BusyReceiver`: yield the dongle to Jeep Tune.

## Logs and sharing
- `core/DriveLogWriter`, `RollingCapture`, `TuneLog`, `ValueScan`: CSV writers and captures.
- `app/DriveLogStore`: saves files to Downloads/JeepDash. `app/DriveShare`: auto-copies finished logs (drive-*, jeepdash-*) to a folder picked once (Google Drive via the system folder picker); Wi-Fi only by default.
- `app/Diag` + `core/DiagLog`: the app-wide diagnostics log (tag GFX for graphics). `app/VizGfx`: visualizer graphics test. `scene/SceneHost` writes a 3D dash performance line every 10 s. `core/CrashReport`, `Tombstone`, `scene/Trail`: crash records.
- Dash menu: Drive logs > Auto-share, Performance log.

## Maintenance (Jeep only)
- `core/MaintSchedule` (odometer = owner's reading + miles from road speed, factory severe schedule, records, snooze, issues, one-time reminders, text form, CSV), `ManualSearch` (per-page text search, snippets), `CharmTopics` (topic list parser), `CharmCrawl` (offline scope, address safety, page rewriting, back-off), `CombinedSearch` (one ranked list across PDFs, pages and topics). `app/MaintStore` (shared saved state, fed by `LinkService.watchMaint`, also the Oil due gauge), `MaintenanceActivity` (Due, Log, Issues, Manual tabs), `ManualPane`, `ManualStore` (PDFs and index in filesDir/manuals, charm.li pages in filesDir/charm, PDFBox text and highlights), `OfflineStore` (the full offline charm.li copy in filesDir/charm/offline: pages, img, text.log, plan.txt, done.txt), `CharmDownloadService` (dataSync foreground service: Wi-Fi only, 1 request a second, back-off, resumable; onTimeout saves the place), `ZoomPageView`, `Ui`. The dash note comes from `DashActivity.refreshNotice`.

## Fuel
- `core/FuelUse`: flow, mpg, gallons, fill-up calibration (by gaps rule, or by trip miles when drives were missed). `app/FuelStore` (saved state), `app/FuelDialog` (calibrate screen).

## Dash screens and looks
- `app/DashActivity` (main screen, menu, Drive logs), `DashView` + `theme/*` (looks: XP, retro, GT, Jeep, Holo), `core/Layout`, `LayoutCodec`, `GaugeSpec`, `GaugeType`, `DashMenu`, `HoloFace`.
- Silverado looks: `theme/SilveradoTheme` draws the Grid (`s_grid`) and List (`s_list`) from `core/SilveradoFace`; `DashView.tilesTouch` does hold-to-swap and swipe-to-switch (`Chrome.tiles`). Layouts are saved under `Vehicle.layoutKey(look)`.
- `app/GaugeSettingsDialog`, `CodesDialog`, `ScanDialog`, `TuneLogActivity`, `NormalDialog`.

## Holo 3D truck
- `scene/SceneHost` (Filament engine, TextureView, frame draw), `HoloStage` (the scene), `HoloLoop` (frame clock, `core/FramePacer`), `TruckModel` (GLB load, per-part handling), `ModelStore` (owner's GLB files, never in the repo), `Trail` (crash step trail), `ShadowFloor`, `Ibl`.
- Truck lamps (brake glow from slowing, lights after dark): `core/LampLogic`, applied by `TruckModel.setLamps` from `HoloStage.frame`.
- Drive scene (garage parked, highway rolling shot): `core/DriveScene` (which place, dip to black, smear by speed), `core/DriveArt` (where each painted sheet hangs), `scene/Backdrop` (draws them, unlit, material `tools/materials/scenery.mat`), `theme/DrivePainter` (its gauges: wall TV, garage objects, Cinematic, Dash cam), drawn from `DashView.drawDrive`. Art is painted by `tools/scene` (bake.js, gi.py for the garage's ray-traced light and the truck's garage shadow, pack.py, preview.html) into `assets/scene/drive`; lighting maps by `tools/make_ibl.py`.
- Truck model slots: `ModelStore` (Final, Final slim, Lite, Slim lite; `active`/`setActive`, then `HoloStage.reload()`).
- `core/TruckRig`, `TruckPose`, `TruckMotion`, `BodyMotion`, `QualityMode`, `HeatGuard`: model parts, pose and motion, quality and heat steps.

## Visualizer and DEH display
- `app/VisualizerActivity`, `VisualizerView`, `VizPainter`, `VizEffects`, `MilkDrop`, `Gpu*` looks, `DehLook`, `DehClips`; `core/Spectrum`, `VizTune`.

## Sound and Kenwood
- `app/SoundActivity`, `SoundEngine`, `SoundPrefs`, `SoundProfiles`, `LosslessPlayer`; `core/Sound*`, `Fft`, `FirDesign`, `Convolver`; Kenwood stereo link: `core/Kenwood*`, `app/StereoLink`, `StereoSocket`, `ProbeActivity`, `ListenActivity` (on branch batch-sound).

## Rules of the repo
Push to main releases (`dash-N`, never tag by hand); `batch-*` branches build only. No .bin files, dongle MAC/id, purchased GLBs, brand logos. Keep README Help current.
