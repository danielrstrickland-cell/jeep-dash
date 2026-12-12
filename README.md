# jeep-dash

Copyright (c) 2026 Daniel Strickland. All rights reserved. See [LICENSE](LICENSE).

Digital dash for a 1997 Jeep Grand Cherokee (ZJ) running a 1998 5.9 JTEC engine computer,
reading live data through a GearWrench GWSMARTBT Bluetooth dongle.

**Current stage: link test.** Nothing here is the finished dash yet.

- `app/`: *Jeep Link Test*, a throwaway Android app that connects straight to the dongle
  and reads RPM and coolant (generic OBD2 over ISO 9141-2, and Chrysler SCI).
  GitHub Actions builds it on every push; grab `jeep-link-test.apk` from the newest Release.
- `docs/`: the same test as a web page (Chrome Web Serial), plus protocol notes.

## Live position for Jeep Tune's table viewer

While a Tune log is running, the dash sends the engine speed and MAP it already polled to Jeep Tune (at most 5 per second):

- Action: `com.strickland.jeepdash.action.LIVE`, sent with `setPackage("com.strickland.jeeptune")`.
- Extras: float `rpm`, float `map_kpa`, long `t` (dash clock, ms).
- Sent only while a log that reads both values is running (not Cold start, which has no MAP). Nothing new is sent to the engine computer.

## GPS speedometer check (Cruise log)

The Cruise tune log also records `GPS speed` and `GPS accuracy` from the tablet's GPS (platform LocationManager, about 1 Hz; location is asked for only when a log that needs it starts, and the channels are listed in `# missing=` if it is refused). From pairs of the engine computer's raw speed and GPS speed (GPS accuracy 10 m or better, both at least 25 mph, steady within 1 mph over 3 s) it takes the median of gps/pcm. When the log stops, the Tune log screen shows e.g. "Speedometer reads 3.6% low, 57 samples, suggested constant 0x...", and the CSV ends with `# speed_ratio=`, `# speed_samples=`, `# speed_spread=` and `# suggested_constant=` lines. The suggested constant is 28800000 x ratio (stock constant, flash 0x045A); it is only shown, never written.

## Auto brightness

The XP look's Brightness setting is Auto (default), Always light or Always dark. Auto uses the ambient light sensor: dark after 10 s under 15 lux, light after 10 s over 60 lux. Without a light sensor it uses sunset and sunrise at the tablet's last known GPS position; with neither it leaves the screen as it is.

## Help

**Hot stall watch (menu > Car and connection).** Reads only. While it is on, the dash asks the engine computer for just 11 values (RPM, speed, battery volts, manifold, throttle, timing, both fuel trims, coolant, intake air, idle steps) with the fast refresh, so each updates faster than in the full log; gauges for other values stay blank until you turn it off. It arms once coolant is 170F and the engine has run. It then watches for RPM dropping 300 or more in a second, RPM under 200 after running, volts under 12.0, or short fuel trim jumping 15 points. When one happens it saves a capture (30 s either side, named drive-...-stallwatch-crank/battery/fuel/unclear.csv, shared with the other logs) and shows a message with the likely cause: crank sensor (RPM fell while volts and fuel stayed steady). Turning the key off looks the same as a stall when the Jeep is stopped, so a capture made while stopped has -stopped in its name and the message says to ignore it if you turned the key off, battery cables (volts dipped first), or fuel (trims or manifold moved first). Tap the menu entry for its status and the last event.

**Auto-share drive logs (Diagnostics > Drive logs > Auto-share).** Pick a folder once, for example a Google Drive folder, with the system folder picker (choose it under Drive in the left list). From then on every finished drive log, MARK capture, engine-stopped capture and performance or benchmark file is copied there by itself, once each. No sign-in is needed; the Drive app does the upload. Wi-Fi only is the default; tap the button to allow any connection. Only date-and-time file names are used.

**Picking the Drive folder, step by step.** Drive logs > Auto-share > Pick folder. In the picker tap the menu (three lines, top left), choose Drive, open or create a folder, tap Use this folder. If you pick a folder on the tablet's own storage the app says so and does not keep it. If the picker says "couldn't create folder", make the folder in the Drive app first, then pick that existing folder (the app itself never creates folders). Fallback: Drive logs > "Send all unsent logs" sends them through the share sheet. Tap Test now to write a small test file and see success or the exact error. Wi-Fi only is on by default; Test now ignores it.

**Fuel calibration without the tablet or dongle.** If some drives since the last fill-up were not counted, type the trip-odometer miles since that fill-up in the Calibrate box. Only the share of miles the dash counted is compared with the pump's gallons, so missed drives no longer cause an error. It needs at least 20% of the miles counted and 2 gal.

**Log names.** Drive logs are named in plain words when the drive ends: "Fri Dec 11 5.26pm, 20 min drive.csv". A capture made during that drive starts with the same time: "Fri Dec 11 5.26pm, end engine stopped 5.46pm.csv", "..., mark 5.30pm.csv", "..., misfire P0303 ...". A drive's log now closes 90 seconds after the data stops (it was 5 minutes), so it is shared a few minutes sooner. While a drive is still being written it keeps a temporary drive-date-time name.

**Performance log (Drive logs > Performance log).** Saves frame times for the 3D dash and the whole window (main thread, GPU, buffer swap, late frames, heat), graphics test results and errors, and opens the share sheet. Auto-share sends it too.

**Frame rate (menu > Look > Frame rate).** Auto follows the Quality mode; Max runs the 3D dash at the screen's fastest rate (90 on the tablet), or pick 60 or 30. A lower rate runs cooler.

**3D truck detail (menu > Look).** Auto picks the truck file by Quality mode; Lite always uses the lighter truck file (if you loaded one), which costs the GPU far less.

**3D resolution (menu > Look).** Full draws the 3D view at the screen's own size; 1080p draws it as if the screen were 1920 wide and the screen scales it up, which is lighter on the GPU. Gauges and text stay sharp either way. The choice is remembered.

**Benchmark / debug run (menu > Look).** A scripted, repeatable run of about 3 minutes: what each layer costs, each render feature switched off in turn, the three frame-rate caps, and a stress phase that raises the render scale until the frame rate falls over. It gives a score and per-test numbers, saves a jeepdash-bench file and Auto-share sends it. Run it before and after a change to compare. Leave the screen alone while it runs.

**Graphics toggles and Resolution scale (menu > Look).** Switch MSAA, 3D bloom, shadows, ambient occlusion, glow layers and scanlines on or off, or change the render scale, to try a fix without a new build. They reset on restart (or with Reset).

**Pause for Jeep Tune.** When the Jeep Tune app is reading the engine computer, Jeep Dash lets go of the dongle so both apps don't fight over it. The dash shows "Paused — Jeep Tune reading". It reconnects by itself when the read ends, or after 90 seconds of silence, so you don't need to do anything.

**Engine tests (Diagnostics > Engine tests, Jeep only).** Runs the engine computer's own diagnostic tests, for diagnosis only; nothing is written to its memory. With the engine idling warm (175 to 230F), in Park (tick the box): Cyl 1 to 8 switches that cylinder's injector off for 10 s, and "All 8 in a row" does each in turn, 20 s apart. The bars compare the rpm drop per cylinder; a much smaller drop than the others marks a weak cylinder or a leaking injector. Purge shut holds the purge valve closed for 10 s (short trim moving toward 0 means purge vapor was making it rich); Purge fully open shows how loaded the charcoal canister is. With the key on and the engine off: Purge click, Idle air motor (listen at the throttle body) and Fuel pump (10 s; with a gauge on the rail, read the pressure and how well it holds afterwards). A test stops on its own when its time is up, on Stop, if rpm drops under 500, coolant passes 235F, the Jeep moves, or readings stop; leaving the screen stops it too. The engine computer also refuses a running test when not warm and stopped, and ends it by itself unless the dash keeps asking. Each test and its readings are saved in Downloads/JeepDash as engine-test-date-time-test.csv.

**Tune log (Diagnostics menu).** Pick one of four profiles: Idle, Cruise, Cold start, or Pull. Follow the on-screen steps, tap Next step as you go, then tap Stop and save. To share the file, tap Send to Claude, which opens the share sheet. Pick Google Drive and the tuning folder.

**Speedometer check.** After a Cruise log, a card shows how far off the speedometer is compared with GPS, along with a suggested correction. The card is for information only. Nothing is written to the Jeep.

**Misfire catcher.** When you read codes and a misfire code is present, the app saves the 30 seconds before and after the event as a CSV file. You don't need to start anything.

**Auto night mode.** In the Brightness setting, choose Auto, Always light, or Always dark. Auto uses the light sensor if the tablet has one. Otherwise it uses sunset time.

**Holo look (Switch look, or Setup > Look).** The hologram face from the mockup: rpm and speed arcs round a 3D
truck, slim panels down both sides. Tap the truck: it spins round once. Hold it: the hood (or the liftgate)
opens; hold again or drive off to close it. The truck leans and pitches with the Jeep: from the tablet's motion
sensor once it sits steady in its mount for a few seconds, otherwise from GPS. Everything is editable as in the
other looks: Edit, then drag, resize or tap a panel to choose its reading, style (panel, big readout, ring,
hexagon, arc left or right of the truck) and depth (behind the truck, level, or in front). Hide gauge removes
one; + Gauge or "Put the 3D truck back" brings things back; Reset puts the mockup's layout back.

**Load truck model (Setup > Look > 3D truck).** Four slots: Final, Final slim, Lite and Slim lite. Tap an empty
slot to pick that .glb file on the tablet; it is copied into the app, never into the app's public files. Tap a
loaded slot to switch to it straight away (the dot marks the one in use, with its triangle count); hold a slot to
replace its file. Auto picks for you: the lighter models in Power saver, the fuller ones otherwise. Slim models
have no interior or exhaust and draw faster. Parts named hood, liftgate (or gate) and wheel FL/FR/RL/RR move.
"Forget all models" goes back to the bundled stand-in. The same screen sets how hard the body leans (realistic to
exaggerated) and the lighting.

**Truck lamps.** The 3D truck's brake lights come on when the Jeep slows firmly (worked out from speed, not the
brake pedal). Between 7 pm and 7 am, while rolling, the tail lights and headlamps glow too.

**Drive scene (Setup > Look > 3D truck > Scene).** Instead of the projector room: the truck sits in a garage
while parked and rolls down a highway once you move, seen from the front corner. Setting off, it pulls out of
the garage and comes up into the highway shot; after a stop it backs into the garage again. The road, trees and guardrail
streak more the faster you go; a few seconds after stopping it cuts back to the garage. In the garage the
readings are things in the room: the wall TV shows speed and rpm, a battery tender shows volts, a shop gauge shows
coolant and a scan tool shows fuel trims. On the highway choose the gauge look: Cinematic (a clean strip along the
bottom) or Dash cam (readings round the edge with a REC mark). Highway demo shows the highway while parked, with
the road moving and the wheels turning as if at 55 mph; the gauges keep showing the real readings.

**Quality mode (Setup > Look).** Ultra: 30 frames a second, sharpest picture, soft shadow under the truck,
strongest glow. High (normal): 60 frames a second, dropping to 30 when nothing moves or changes. Power saver: 30
frames a second (about 12 when still), lighter picture, no glow; cooler and easier on the battery.

**Hologram effects (Setup > Look).** Off for a clean look: no scanlines, flicker, colour fringe or glow, and
panels appear without the animation.

**Calm while moving (Setup > Look, on by default).** Above 5 mph the flicker, the arc sweep and the panel
animations stop so nothing distracts; the readings keep updating. Back below 3 mph it livens up again.

**Tablet heat and battery.** The dash watches the tablet's battery temperature, charge and Android's heat status
all the time, behind any screen. Gauges: Tablet temp, Tablet battery, Tablet heat, Tablet current (blank if the
tablet does not report it); they are in the drive log too. A small thermometer shows in the top-left corner when
the tablet runs warm; tap it for the figures. Warnings: battery at 45 °C (113 °F), "Tablet overheating, shade or
cool it" at 50 °C (122 °F), and battery at 15% when not charging; when the dash is not in front they come as a
notification.

**Heat protection (Setup > Look, on by default).** When the tablet gets warm, Ultra drops to High; hot, any mode
drops to Power saver; very hot, the 3D truck pauses and the face shows plain gauges. Your mode comes back after
the tablet has been cool for 2 minutes.

**After a crash.** The next start shows what went wrong, with Share to send it, then starts safely: the 3D
truck is off until the next update, and a dash left on Holo comes back in Jeep style (Switch look returns to
Holo, flat). **Last crash report (Menu > App)** shows the most recent crash Android remembers at any time.

**Visualizer glow and CRT filter.** The picture now runs through the tablet's graphics chip. Bright parts glow, and an optional old-TV filter adds curved glass and scanlines. Set both on the hidden menu's Effects tab. The glow needs Android 12, and the CRT filter needs Android 13.

**Visualizer menu.** The visualizer has one button, top left, set below the status bar. Tap it for the side menu: Dash, Look and Colors (with arrows), Bars, Tune this look, Effects and presets, Hide controls, and Music. The button fades after 10 seconds untouched; touch its corner to bring it back. A three-finger tap hides everything, and another three-finger tap (or holding the top-left corner) brings it back. The tune window has four tabs: Look tunes the look on screen, Colors picks a profile, Effects holds settings shared by every look, and Presets saves and loads 3 full setups. Turn on Dark menus in Effects for a dark style.

**Swirl.** Swirl is drawn in the Windows XP media-player style: glowing ribbons traced from the music, mirrored, get twisted round the middle (more near the centre), pushed outward and softened each frame, so they smoke away in spirals in drifting colours. Trail length sets how long the smoke lasts; Spin and Zoom set how hard it turns and spreads. It runs on the graphics chip (Android 13 and up); older tablets get the previous Swirl.

**MilkDrop.** The MilkDrop look runs real MilkDrop presets on the tablet's GPU through projectM (the open-source MilkDrop engine), fed by the same sound as the visualizer and held back by Speaker delay. It switches preset on the drop, but never sooner than Hold at least (5 to 60 seconds). In the side menu, Prev and Next step through presets, Lock holds the one on screen, Favourite stars it, and Play picks All presets, Favour starred (starred ones come up three times as often) or Only starred. Its tune settings: Change on the drop, Hold at least, Drop sensitivity, Play, RPM colour shift (engine rpm turns the colours round the colour wheel), G-meter sway and Preset name flash. The CRT filter works on it too; the glow is off for MilkDrop (many presets glow on their own, and it doubles the GPU work) unless you turn on Glow on MilkDrop. Each preset sets its own detail: it starts at 70%, drops when that preset cannot keep the Quality frame rate, rises when it has room, and is remembered for next time. Presets that stay slow even so come up less often. 50 presets come with the app; Download 10K preset pack (in its tune settings) fetches the full Cream of the Crop pack and the MilkDrop texture pack once, over Wi-Fi or hotspot. The graphics log records the frame rate of every preset that plays and marks the ones under 40 fps as SLOW. MilkDrop needs the 64-bit tablet build; on 32-bit devices that look shows smooth bars.

projectM (libprojectM) is free software under the GNU LGPL 2.1, by the projectM team: https://github.com/projectM-visualizer/projectm. It is built unmodified from a pinned commit by `app/src/main/cpp/CMakeLists.txt`, and this repository's full source lets anyone rebuild the app with a changed projectM. The presets are from https://github.com/projectM-visualizer/presets-cream-of-the-crop (curated by ISOSCELES; see `app/src/main/assets/milkdrop/PRESETS-LICENSE.md`).

**Visualizer on the Cayenne.** The Cayenne's head unit gets the visualizer too (Setup › Music visualizer), kept simple and to the looks its smaller graphics chip handles: Blocks, Smooth, Bass ring, Swirl, DEH display, and MilkDrop when the head unit can run 64-bit apps. Its side menu has Look, Colors, Bars, Hide and Music, plus Graphics test and Share graphics log at the bottom; there is no tune window. It starts on the 80s colours with no glow, no particle storm, 32 bars and Quality on Auto, so run Graphics test once to let each look find its best rate; Auto speaker delay is off there because the head unit plays straight to its amp. Two colour profiles were added everywhere: 80s (the digital dash's green, amber and red) and Roma (rosso and silver); RPM follows the Cayenne's rpm.

**Music EQ gauge (Cayenne).** In EDIT › + GAUGE, Music EQ adds a segmented equalizer strip you can place and size like any gauge: green, amber and red segments on the 80s face, rosso and silver on the Roma face. It listens to whatever the head unit plays, only while it is on screen. It needs the sound permission the visualizer asks for, so open the visualizer once first.

**Low-end devices.** On a machine with under about 3 GB of memory (like the Cayenne's head unit), the visualizer starts light: Quality Auto, no glow, no particle storm, 32 bars, Swirl's smoke drawn at a third of the screen size and MilkDrop presets starting at 50% detail.

**Visualizer graphics log.** In Tune › Presets, Run graphics test plays every look for 4 seconds with effects on and then off (about 80 seconds), recording the frame rate, the slowest frames, the GPU's time per frame, the 3D detail each look settled at and the tablet's temperature status. While you use the visualizer, it also logs a line like that every 20 seconds. Any look under 90% of the Quality frame rate is marked OVER BUDGET and named at the end of the test. Share log sends it all as a text file (also saved to Downloads/JeepDash) so it can be used to tune the graphics for this tablet.

**Visualizer effects.** On the Effects tab: Glow, CRT filter, Blend between looks, Speaker delay (Bluetooth lags the sound; raise this until the beats land exactly with what you hear, about 0.2 s to start), Auto speaker delay (on by default: every 20 seconds while music plays from the tablet, the microphone listens for 6 seconds and matches the bass it hears from the speakers with the bass that went out, then sets Speaker delay to the measured lag; only loudness readings are used, nothing is recorded or kept), G-meter tilt (how far the liquids and road lean when you turn and brake), Quality (the tablet's screen only runs at 90 Hz, so these are the steady rates it can show evenly: Max · 30 draws at full resolution, Balanced · 45, the default, at 90% detail, and Smooth · 90 at 60% detail. Auto draws at full detail and gives each look the steadiest rate the last graphics test measured it can hold: every screen refresh, every second or every third (30 fps until the test has run). Detail also drops by itself if frames run slow, but never below the Priority set on Road, Mandelbrot and Sub cam: Sharp keeps full detail, Balance goes no lower than 60%, Smooth down to 30%), Show FPS (a tiny frame counter in the bottom-right corner), and Fade menu button.

**3D looks.** These need Android 13 or later. On older tablets they show smooth bars instead. Road drives at the Jeep's real speed past sidewalks and street lamps, between buildings that are the equalizer (bass on the left, treble on the right), and bends when you turn; if the bends go the wrong way, use Flip turns in its tune settings. Without the Jeep connected, it cruises with the music. Mandelbrot is an endless fractal dive whose speed follows engine rpm. Smooth now shows 3D bars; turn off 3D bars in its tune settings for the flat ones. Road has City buildings on by default: real 3D blocks (glass towers, brick mid-rises and offices) whose lit floors climb with the music, bass on the left and treble on the right, with shops at street level, stepped tops and antennas. Building height goes up to 4x and Building width sets how big the blocks are; turn City buildings off for the old bars. Sub cam shows your 15-inch sub, built to the EVL-15's published sizes, in a carpeted ported box at an angle, so you can see the cone travel. The cone moves on the real driver's physics (its moving mass, suspension, motor, the box air and the port tuning), so it pushes, overshoots, rebounds and settles, and bottoms out past Xmax. Its tune settings: Motion (Slowed shows every push and rebound, Real speed is true speed with motion blur), Camera angle, Zoom, Excursion (how hard the amp drives it), Stiffness, Damping, Box tune (set to 34 Hz; replace it with your box-tune estimate), Show box (turn it off for a cutaway of the whole driver: spider, coil former, magnets and pole all moving), Excursion readout (live millimetres, red past Xmax), Port air, LED ring and Camera sway. DEH display (it replaced Dolphins) fills the screen like an early-2000s organic-EL head-unit panel, 256 dots across: full, shaded pictures in four tones with the dot-by-dot dithering those panels had, in bright cyan and white on black, and a column of eight short level bars stacked bass to treble with the EQ curve, LOUD and S/W on the right. Pick what it shows under Display in its tune settings: Dolphin (dolphins as dark, sharp shapes against bright sky and lit water, leaping out of the water every few seconds and on bass hits, with a swimmer below), Race (a sports car down the road, at the Jeep's speed when connected), Clock (big digits, a spinning globe and the seconds), VU (twin needle meters with real needle swing), Cube (a shaded cube over a grid), Piston (one bank of a V8 turning with the rpm, firing on the bass) and Clips. Clips plays .lkd animation files you bring yourself: open the side menu on this look, tap Import .lkd clips and pick the files, or a zip of them; each plays three times round, then the next (Clip speed sets the frame rate). They stay only on the tablet, and importing again replaces them. Other settings: Display colour (OEL blue, P9000 with blue, green, yellow or orange, or Profile), Dolphin jumps, Glow, Dot grid, Track and time (the song and play time along the top) and Level column. The built-in pictures are original drawings. If the phone's status bar comes down over the visualizer, it tucks itself away again after three seconds. It works on every tablet and on the Cayenne. Particle storm, on the Effects tab, throws sparks up on every bass hit over any look; set it to 0 to turn it off.

**Silverado (Setup > Car and connection > Vehicle: pick Chevy Silverado).** The 2003 Silverado 1500 (4.3 L V6, 4L60E automatic, 2WD) is the dash's third vehicle, set up for a Galaxy S23+ on its own: the app restarts as "Silverado Dash" and keeps its own looks, layouts, gearing, speed correction, fuel figures and normal readings, apart from the Jeep's and the Cayenne's. Its main look is the Grid: 20 big-number tiles (speed, rpm, gear, transmission temperature, coolant, MPG now and for the trip, volts, fuel level, intake air, long and short fuel trims for both banks, timing, knock, manifold pressure, load, throttle, air flow, front oxygen sensor and converter slip), each with a small name, the figure and its unit, and a thin strip along the bottom with the link state, REC, Codes, MARK and the menu. Swipe sideways to switch to the List, the same readings as plain name and value rows; XP and Retro are still under Setup > Look > Switch look. Press and hold any tile to swap what it shows (the same screen as a gauge's settings). There is no 3D truck, Holo look, Sound hub or Kenwood link for the Silverado, and none of the Jeep-line extras (fast refresh, hot stall watch, engine tests, timing pulled, the tablet heat watch). Drive logs, MARK, Record everything, Fuel calibrate, Trouble codes, Normal readings, the Tune log, Speed correction, Auto-start, the Music button and the Visualizer (light looks only) all carry over.

**Setting up the Silverado's live link (Find truck link).** The truck's engine computer talks J1850 VPW, and nobody could capture the GearWrench app on the truck, so the dash finds the dongle's setting for that line itself. On the owner's truck it is found: the setting is **03A** (the dongle's J1850 VPW line code 03, no baud frame), saved in the app, and the truck answers with its supported readings, engine speed and stored codes. If the setting is not saved (a new install), put the key on (engine off or idling), plug the dongle in and open Diagnostics > Find truck link only (Silverado), or just run the Full truck test, which does it first; the dash also offers it on its own the first time, while no setting is saved. It tries the dongle's two J1850 settings (VPW, then PWM), each with and without a baud setting: four tries, under a minute, with a progress line such as "Trying setting 0x03 (A)... 1 of 4". When one answers, it is checked twice more, engine speed and the stored codes are read once, the setting is saved and the gauges start. Until then the strip says "Silverado link: run Diagnostics > Find truck link", readings show "--" and nothing is sent to the truck. The probe only reads. If it finds nothing, tap Share at the end and send the log (a text file, also kept in Downloads/JeepDash as silverado-probe-date.txt). After that the dash reads the standard OBD-II values the truck says it supports (about 22 of them, none above PID 20: so no battery volts from the computer and no run time, those tiles stay "--" and are never asked for), plus the trouble-code list, and clears it from the Codes screen after you confirm with the engine stopped; it writes nothing else.

**GM extras on the Silverado (need confirming).** Transmission temperature, fuel level, knock retard and the computer's own gear, converter slip and battery volts are GM-only readings, not standard OBD-II. Their numbers come from forum posts and have to be checked on the truck, so they are in the list marked "GM extra, unconfirmed", are not read by default and show "--" until they are. Diagnostics > Scan GM values is the scan that looks for them (see Help below). The Gear and TCC slip tiles are worked out from engine speed against road speed in the meantime (like the Jeep's), so they work with the standard readings alone. Battery volts is the standard "control module voltage" reading, which some 2003 trucks do not answer; then the tile stays "--". MPG comes from the air-flow reading (petrol burnt at 14.7 to 1) and the fill-up calibration corrects it.

**Full truck test (Diagnostics, Silverado; the first item).** The one test to run at the truck, so there is one log to send instead of several rounds of updates. Key on, engine idling and warm, parked; tap Start. It takes about 10 minutes and only reads: nothing is cleared, written or changed. It shows "Step 3 of 6: reading every gauge..." and Cancel stops it at any time. The steps: (1) the dongle's information and the battery voltage at the OBD socket; (2) the truck link (the saved setting, or, if none is saved, the link search, and the hit is saved); (3) which readings the truck supports; (4) every supported reading read 5 times a moment apart, decoded with the dash's formulas so each gauge can be checked, plus the check-engine light state, O2 sensor locations and OBD standard; (5) the stored and pending trouble codes, with their names (never cleared); (6) the GM extras scan. A step that fails is noted and the test carries on when it can. At the end tap Share and send the one log file (`truck-test-date.txt`, also in Downloads/JeepDash): the top block says how each step went in one line each, then a table of min/max/last per reading, then every message sent and received with a time, then the list of GM answers. The older Find truck link and Scan GM values items stay below it for running those alone.

**Trouble code names.** The Codes screens show a short plain name beside each code, for example "P0128 Thermostat: engine slow to warm up", for the standard OBD-II codes (P0000-P0999 and the common P2xxx) on the Silverado and the Cayenne, plus a few GM-only P1xxx codes on the Silverado only; the Jeep keeps its own list of names. A code the dash has no name for says "Tap to look it up", and tapping it searches the web.

**Scan GM values (Diagnostics, Silverado, needs the saved truck link).** Warm the engine up first and leave it idling (parked, handbrake on, key on), then open Diagnostics > Scan GM values and tap Start. The app asks the engine computer for GM enhanced readings one at a time (the same kind of read-by-number request a scan tool makes, about 1,536 of them in ranges 1100-11FF, 1200-12FF, 1900-19FF, 1000-10FF, 1300-13FF and 2800-28FF, likeliest first), shows "Reading 0x1940... 345 of 1536" and takes roughly 8 minutes; Cancel stops it. It only reads: nothing is cleared, written or tested. At the end tap Share and send the log (text file `gm-scan-date.txt`, also in Downloads/JeepDash): the first line (RESULT) says which header worked and which readings answered with their raw bytes, then every message sent and received, then a short list (pid,bytes,hex) at the end.
