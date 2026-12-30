# GearWrench GWSMARTBT (XTOOL OEM) — protocol notes from iPhone capture 2026-11-20

Device: GWBT-xxxxxxx, Bluetooth Classic, Realtek, EA protocol `com.xtooltech.btprotocol`.
SDP records: Apple iAP2 service (00000000-deca-fade-deca-deafdecacaff) on RFCOMM ch 3,
standard Serial Port 0x1101 ("serial port") on RFCOMM ch 4.
iPhone transport: RFCOMM ch 3 -> iAP2 (ff 5a) -> session 2 (External Accessory) -> XTOOL frames.
Android transport: expected Serial Port (ch 4) carrying the same XTOOL frames; unverified.
Chrome Web Serial on Android (Chrome 158, page opened from a file) listed no devices at all.

## Vehicle
1997 ZJ body, 1998 5.9 JTEC PCM.
- Generic OBD2 = ISO 9141-2 (5-baud init to 0x33, keywords 08 08, 10400 baud, sum checksum).
  The app tried J1850 VPW first (CRC 0x17) and got no answer.
- Enhanced = Chrysler SCI (7812.5 baud; dongle switches to 62500 before each F4 read).

## XTOOL frame
TX: `55 aa | seq(2) | len(2) | ~len(2) | payload | ck`   RX: same with `aa 55`.
ck = NOT(XOR of all bytes after the 2-byte magic).
Payload: `01 | innerLen(2) | inner`. RX ack `00 00 02 00 00`, then reply `01 | len(2) | data`; `01 ff ff` = no response.

## Commands (inner)
- `60 cb/c8/c1/d3/c0/c9` device info (c1 -> 16-byte id, d3 -> "a140", c0 -> 77 10 2e 80). No auth challenge seen.
- `60 05 xx 01` select line/protocol (02 = K-line 5-baud init, 01 = K-line, 19 = Chrysler SCI, 07 = CAN).
- `60 01 ..`, `60 02 00 00 <baud16> 00 08` (0x28a0 = 10400, 0x1e84 = 7812, 0xf424 = 62500), `60 03/04/06/08/0c` timing/filters/keep-alive.
- `61 05 1e 33 02 02 01 e0 00 00 00 05` = 5-baud init to 0x33 -> reply `.. 08 08 ..` (ISO 9141-2 keywords).
- `61 04 | len(2) | msg | flag` send vehicle message, get reply.

## Generic (ISO 9141-2) — what the dash sends (matches `Protocols.java`)

Set-up, in order: `60 05 02 01`, `60 01 09 c5 92`, `60 03 00 50 03 e8 00 37 00 05`, `61 06 01`, then a
5 s wait, then the 5-baud wake-up `61 05 1e 33 02 02 01 e0 00 00 00 05`. The wake-up answer comes back as
payload type `02` (`02 00 02 08 08 ..`), about 2.3 s later. First request `61 04 00 06 68 6a f1 01 00 c4 ff`
(supported PIDs; an answer means the line is up). Then `60 04 00 06 68 6a f1 01 00 c4 02 58 01`
(keep-alive message every 600 ms), `60 06 ff` (keep-alive on), `61 06 02 00 03 48 6b d1 00 00` (reply filter).

Read: `61 04 00 06 68 6a f1 01 <pid> <sum> 01`, answer `48 6b d1 41 <pid> A [B] <sum>`, about 290 ms each.
Supported PIDs on this Jeep: 01 03 04 05 06 07 0b 0c 0d 0e 0f 11 13 14 15 1c 1e.

Leaving: `60 06 00`, `60 0c 13 88 ff ff ff ff`, `60 06 00`. The keep-alive must be off before the Jeep
line is used, or it talks over it.

On the tablet the first wake-up after connecting sometimes gets no answer and the second works.

## Jeep line (Chrysler SCI, JTEC) — what the dash sends

Set-up: `60 05 19 01`, `60 01 49 c4 21`, `60 02 00 00 1e 84 00 08` (7812.5 baud),
`60 03 00 78 07 d0 00 14 00 05`, `61 04 00 01 10 01` (answer `10 05 96 7e 6d 6b 6a fe 69`).

Read: `60 02 00 00 f4 24 00 08 ff` (62500 baud, fast mode) then `61 04 00 0N f4 <id> [<id>] 01`.
A one-id answer is `<id> <value>`. A two-id answer is `<high value> <second id> <low value>`.
About 220 ms per read. `60 02 00 00 1e 84 00 08 ff` drops back to slow speed.

The GearWrench app itself reads two-id answers wrongly: it takes the echoed second id as the high byte.
That is why it shows engine speed stuck at 352-383 rpm, 53 mph while parked and a 1728 rpm target idle.

## Jeep-line live data (table F4)

Ids and scalings: second capture of the GearWrench app (engine running, whole list scrolled), checked
against the generic line on the same evening and against the open-source ChryslerScanner project's JTEC
table. "A" is the value byte, "AB" a two-id value (A high, B low).

| id | value | scaling | in the dash |
|----|-------|---------|-------------|
| 0a 0b | engine speed | AB / 8 rpm | rpm |
| 0c 0d | vehicle speed | AB / 64 mph | speed |
| 0f | battery voltage | A x 0.0625 V | batt_v |
| 10 | battery/ambient temp sensor | A x 5/255 V | |
| 11 | battery/ambient temperature | A - 64 degC | batt_temp |
| 12 | throttle sensor | A x 5/255 V; A x 100/255 % equals generic PID 11 | throttle |
| 13, 14 | minimum / calculated throttle volts | A x 5/255 V | |
| 15 | coolant sensor volts | A x 5/255 V | |
| 16 | coolant temperature | A - 64 degC | coolant |
| 17 | MAP sensor volts | A x 5/255 V | map_v |
| 18 | manifold pressure | A x 0.412 kPa | map_kpa |
| 19 | barometric pressure | A x 0.412 kPa | baro |
| 1b | upstream O2 volts | A x 5/255 V | o2_front |
| 1d | intake air sensor volts | A x 5/255 V | |
| 1e | intake air temperature | A - 64 degC | iat |
| 1f | knock sensor volts | A x 5/255 V | knock_v |
| 21 | cruise switch volts | A x 5/255 V | |
| 27 28 | injector pulse width | AB / 256 ms | inj_ms |
| 2b | long-term fuel trim | signed A x 100/384 (0.26) % | ltft |
| 2f | spark advance | signed A x 0.5 deg | spark |
| 35 36 | target idle | AB / 8 rpm | target_idle |
| 37, 3e | target / actual idle motor steps | A | iac_cmd (37), iac (3e) |
| 3a | charging voltage target | A x 0.0625 V | charge_v |
| 3b | cruise set speed | A x 0.5 mph | |
| 43 | adaptive cell id (the fuel trim cell in use) | A | learn_cell |
| 44 | short-term fuel trim | signed A x 100/384 (0.26) % | stft |
| 48 | downstream O2 volts | A x 5/255 V | o2_rear |
| 4a | closed-loop timer | A x 0.0535 min | closed_loop_min |
| 4b 4c | time from start | AB x 0.000209 min | since_start_min |
| de | fuel level sender volts | A x 5/255 V | fuel_v |
| e3 | engine load | A x 100/255 % | load |

Seen but not used yet: switch and relay state bytes (0e, 3c, 3d, 3f, 40, 41, 42, 4e, 4f, 60, 7a, 7b, 8e,
ee), fuel level and fuel used (df, e0), transmission temperature (9b), total knock retard (30; this
engine computer answers f0/0f alternately, so it is not real data here).

The app also uses slow-speed requests (`14 46` throttle percent, `14 42`, `1a 03`, `1a 04`) and table
`f3` (purge readings). The dash does not send those.

## Jeep line: stored codes (captures of 2026-11-20 and 2026-11-22)

All at slow speed: the app sends `60 02 00 00 1e 84 00 08 ff` before each request.

| Request | Answer | Meaning |
|---|---|---|
| `61 04 00 01 10 01` | `10 <one byte per code> fe <sum>` | Stored-code list; `fe` ends it, `fd` is not a code, the last byte is the sum of the rest. `10 fe 0e` is an empty list. |
| `61 04 00 01 17 01` | `17 e0 e0 e0` | Erase stored codes. `17 00` means refused (engine running). |
| `61 04 00 02 23 01 01` | `01 01 f0` | Erase all fault data; the app sends it straight after the erase. |

With codes stored the Jeep answered `10 05 96 7e 6d 6b 6a fe 69`. The GearWrench app's Read DTC screen
showed four of them as P1682 (`05`), P0463 (`96`), P0138 (`7e`) and P0303 (`6d`); `6a` to `6e` are the
misfire codes P0300 to P0304 and `ae` to `b1` are P0305 to P0308. The names of the other code numbers
(`SciCodeNames`) are cross-checked against the open-source ChryslerScanner project's list for this family of
engine computers. The dash shows a P number only where it is confirmed, and the Chrysler number otherwise.

The app's Read DTC also sends `61 04 00 01 32 01`; this Jeep just echoes `32`. In the ChryslerScanner notes
that request is the diesel computers' version of the same list. The dash does not send it.

Other requests in the same family that the dash does not send: `23 02` (reset learned fuel trim), `23 03`
(reset idle-air counter), `13` (actuator tests), `19` (set idle speed), `1c` (write memory).

## Fast refresh (experimental, Jeep line)

In every capture a Jeep-line read comes back about 183 ms after the request (the GearWrench app manages one
read per 250 ms, the dash one per 225 ms), although the bytes take about 2 ms on the wire. That fits the
dongle's timing command `60 03 00 78 07 d0 00 14 00 05`: 20 ms before sending, then 120 ms (`00 78`) of
silence before the answer counts as complete. With Fast refresh on, the dash sends the same command with
`00 1e` (30 ms). The GearWrench app never does, so this is a guess to be tried on the Jeep: `PollRunner`
starts it only after three good reads, goes back to the captured value after two misses in a row or one
miss in ten, leaves it off if readings then return, and always reads and clears codes at the captured value.
It is a setting in the dongle; nothing extra is sent to the engine computer.

## Jeep line: value scan (2026-11-25)

"Scan all values" sends, for each id from 00 to ef, three passes, exactly the live-data read for one value:
`60 02 00 00 f4 24 00 08 ff` (to the dongle: 62500 baud) then `61 04 00 02 f4 <id> 01`; the answer is
`<id> <value>`. F4 is a RAM table and the id is the address in it: the ChryslerScanner firmware builds its
"whole table" request as the 240 addresses 00 to ef, and treats f0 to ff as table selectors (fe also switches
the line back to 7812.5 baud). So no Jeep-line read may carry an id from f0 to ff (`Protocols.allowed`), and the
scan has its own list that passes only the one-id form (`Protocols.allowedScan`). Nothing else is sent apart
from the Jeep-line set-up above when the dongle is not on that line already.

2026-11-26, the first scan on the truck: id 00 came back as a lone `00` (no id echoed) and every id after it
went unanswered, rpm and coolant included, until the scan stopped itself; live data came back afterwards once it
had set the line up again. So the scan now starts at 01 (00 is written as "skipped"), and when an id goes
unanswered it sets the Jeep line up from the start and asks that id once more; the CSV marks such answers
" (retry)", so an id that knocks the engine computer out stands out.

## Jeep engine computer: stock spark table

The "Timing pulled" gauge compares the timing read over F4 id 2f with the main spark table of the owner's own
engine computer: part 56041519AE, flash read of 2026-11-24, table at 0x286B, 17 engine-speed rows by 9
manifold-pressure columns, degrees = raw / 2 (`SparkTable`). Rows: 608, 704, 800, 896, 992, 1196, 1401, 1606,
1811, 2016, 2413, 2811, 3209, 3606, 4004, 4402, 4800 rpm. Columns: manifold counts (kPa x 2.428) through the
pressure axis 36, 58, 76, 96, 128, 160, 192, 224, 255 -> 0, 32, 64, ... 224, 255, divided by 32; cells blended
in both directions. Checked against the logged drive of 2026-11-24 18:44: logged timing minus the table has a
median of -0.2 degrees, and 61% of 442 warm readings above 900 rpm are within 2 degrees.

## What the dash may send

Reading: `Protocols.allowed()` is the complete list of what live data may send: the set-up commands above,
generic mode 01 reads, Jeep-line F4 reads (ids 00 to ef), the stored-code request and the Porsche's
measured-value reads. `PollRunner` and `KwpRunner` refuse anything else. The value scan's reads must pass
`Protocols.allowedScan` as well.

Writing: the dash was read-only until 2026-11-22, when the owner asked for clearing codes. That is the one
write. `Protocols.allowedWrite()` passes exactly the two erase frames in the table above, and only
`PollRunner.clearCodes()` asks it. A clear is sent only from the Codes screen after the owner confirms a box
listing the codes, and only after the engine speed has been read as zero; the engine computer also refuses
on its own while the engine runs. Still out: actuator tests, resets of learned values, writing memory.

## Porsche Cayenne Turbo (2003): KWP2000 on the K-line

From a capture of the GearWrench app on the car (engine off, then idling and revved). The app first tries
CAN and gets no answer; the engine computer answers on the K-line. Read-only, like the Jeep: the dash
replays the line setup and sends only "read measured values" requests.

Setup, in order (dongle configuration unless noted):

    60 06 00                               stop any keep-alive left running
    60 05 01 01
    60 01 09 c5 02
    60 02 00 00 28 b0 00 08                10400 baud
    60 03 00 64 01 f4 00 37 00 05
    60 03 03 e8 03 e8 00 37 00 05
    61 05 1e 01 02 02 00 41 00 00 00 05    5-baud wake-up of address 01 (engine); answers 01 00 02 ef 8f
    60 04 00 05 81 10 f1 3e c0 01 f4 01    the dongle sends "tester present" every 500 ms from here on
    60 06 ff                               keep-alive on
    60 03 00 32 01 f4 00 37 00 05

Read one group (service 21, local identifier = group number), about 185 ms per read, 3005 reads in the
capture with one unanswered (the last, as the link dropped):

    61 04 00 06 82 10 f1 21 <group> <sum> 01
    -> 9a f1 10 61 <group> <8 x (kind a b)> <sum>

Each value is three bytes. The kind byte says how a and b become a reading, so the computer states its own
units. Kinds the dash uses, all but volts checked against the GearWrench app's screen at idle:

| Kind | Reading |
|------|---------|
| 01 | engine speed, a x b x 0.2 rpm |
| 05 | temperature, a x (b - 100) x 0.1 degC |
| 07 | road speed, a x b x 0.01 km/h |
| 12 | pressure, a x b x 0.04 mbar |
| 15 | volts, a x b x 0.001 |
| 1a | temperature, b - a degC |
| 22 | angle, (b - 128) x 0.01 x a degrees |

Where the dash's values sit (group, slot from 0):

| Value | Group | Slot | Checked against the vendor app |
|-------|-------|------|--------------------------------|
| Engine speed | 0a | 0 | 920 rpm |
| Battery volts | 0a | 1 | not shown there; 13.6 to 13.8 V running |
| Road speed | 0a | 2 | 0 mph (stationary only) |
| Coolant | 0b | 1 | 104.0 F |
| Intake air | 0b | 2 | 75.2 F |
| Camshaft right, left | 14 | 1, 2 | -6.00, -5.00 |
| Manifold pressure | 16 | 3 | not shown; 1000 mbar engine off, 260 to 380 at idle |
| Outside air pressure | 16 | 4 | not shown; steady 1000 mbar |
| Oil temperature | 16 | 6 | 98.6 F |
| Boost target ("Standard Boost Pressure") | 3b | 3 | 14.50 psi |
| Boost sensor | 3b | 6 | not shown; 970 to 1010 mbar at idle |

The dash's boost gauge is manifold pressure minus outside air pressure (both in group 16). It has not been
seen under boost yet.

Since 2026-11-26 a boost or peak-boost gauge can be worked out four ways, picked in the gauge's settings
("Calculated from"); each is its own value id, so two gauges can compare them side by side:

| Choice | Id (peak) | How |
|---|---|---|
| Manifold | `boost` (`boost_peak`) | 16/3 minus 16/4, as before |
| Boost sensor | `boost_s` (`boost_peak_s`) | 3b/6 minus the latest 16/4 (1013.25 mbar until one is read) |
| Combined (the default on the Porsche faces) | `boost_c` (`boost_peak_c`) | vacuum: the manifold; in boost: the average of manifold and sensor |
| Experimental: from air flow | `boost_x` (`boost_peak_x`) | the manifold pressure that would take in the measured air flow (16/1) at this engine speed (0a/0) and intake air temperature (0b/2): ideal gas, 4.511 L, 85 % filling, minus 16/4; blank under 400 rpm |

Readings from other groups are the latest answer of that group (`PorscheCatalog.seen`). At the captured idle the
air-flow estimate gives about 287 mbar against the manifold's 380. Any gauge can also have its own range and red
zone (gauge settings; kept with the layout).

### Stored codes on the Cayenne (capture of 2026-11-22)

The GearWrench app's Read DTC and Clear DTC on the engine computer, on the same line and session as live data:

| What | Sent (inside the dongle frame) | Answer |
|---|---|---|
| Read DTC | `61 04 00 08 84 10 f1 18 00 ff 00 9c ff` | `85 f1 10 58 01 15 25 34 4d`: 58, one code, `15 25` = P1525, status `34` |
| Clear DTC | `61 04 00 07 83 10 f1 14 ff 00 97 01` | `83 f1 10 54 ff 00 d7` after about 0.9 s |

The app showed P152500 "Cylinder bank 1, camshaft adjustment, electrical circuit fault", then "Clear Code
Successfully". Its first tries got no answer because the session had lapsed; it woke the line again (the same
5-baud wake-up and keep-alive the dash uses) and the read then answered in 0.2 s.

The dash sends these two frames and nothing else for codes. The clear is the one permitted write on this car:
only from the Codes screen, only after engine speed (group 0a) reads zero, followed by a fresh read of the list.
The status byte is not interpreted.

### More Cayenne values (capture of 2026-11-22, warm idle)

Each was matched to the figure on the GearWrench screen at that moment. Kinds: 21 = 100 x b / a percent,
14 = a x (b - 128) / 128 percent, 1b = (b - 128) x a / 100 degrees, 0b = 1 + a x (b - 128) / 10000,
0f = a x b / 100 ms, 19 = (256 x b + a) x 0.044 lb/h (the one scale that fits both air-flow lines: 68.64 and
56.98), 36 = a x 256 + b.

| Value | Group/slot | Vendor screen |
|---|---|---|
| Exhaust after / before cat | 0a/4, 0a/6 (kind 05) | 716.00 / 662.00 F |
| Engine load | 0a/7 | 21.05 % |
| Throttle | 0b/0 | 1.96 % |
| Ignition angle | 0b/3 | 2.25 deg |
| Engine torque | 0b/5 | 8.63 % |
| Pedal value | 0e/1 | 4.31 % |
| Lambda right, fuel trim bank 1 | 0f/0, 0f/3 | 1.000, -3.12 % |
| Lambda left, fuel trim bank 2 | 12/0, 12/3 | 1.000, 0.00 % |
| Injection time, total air flow | 16/0, 16/1 | 1.23 ms, 68.64 lb/h |
| Ambient temperature | 17/4 | 71.60 F |
| Brake booster pressure | 34/2 (kind 12) | 7.03 psi |
| Selected gear | 14/0 | 0 in park; 1 and 7 seen while the lever was moved |

Seen but not used, because nothing but zero was on screen to check the scale against: boost control deviation
(1b/7, kind 32), per-cylinder ignition retard and the misfire counters.

## Fuel use, worked out by the screen (both cars)

Neither engine computer reports fuel use; the dash works it out from values it already reads (core `FuelUse`).

- Cayenne: fuel lb/h = air flow (`maf`, lb/h) / (14.7 x lambda). Lambda is the average of `lambda_r` and
  `lambda_l`, either one alone if only one is fresh, 1.0 when both are missing.
- Jeep (no air-flow sensor): fuel lb/h = 8 injectors x 24 lb/h x (`inj_ms` / 1000) x (`rpm` / 120), one
  injection per cylinder every two turns. 24 lb/h an injector is a starting figure; the fill-up calibration
  corrects it.
- gal/h = lb/h / 6.17, times the car's calibration factor (default 1.0).
- MPG now = mph / gal/h: 0 below 1 mph, at most 99, blank when an input has gone stale (it would no longer show on its own gauge).
- Gallons and miles add up between readings (average of the two ends x time); a gap over 2 s adds nothing.
  MPG this drive = miles / gallons once 0.01 gal has been used.
- Calibration at a fill-up: new factor = factor x pumped / counted, refused under 2 gal counted, one step
  limited to 0.5x..2x, factor kept within 0.3..3.
- Incomplete: while moving (the last speed reading at 1 mph or more, trusted for up to 60 s when readings
  stop), time with no fresh fuel reading is counted. Over a tenth of the moving time and over 10 s, the drive's
  totals go blank and the fill-up estimate is refused for calibration.

## Silverado (2003 Chevy Silverado 1500, 4.3 L LU3, 4L60E): J1850 VPW

Not captured yet. What is known comes from the standard, not from the dongle.

Known (SAE J1850 VPW, J1979 over it):
- Request header `68 6A F1` (priority/type 68, all engine computers 6A, tester F1), then mode, data, CRC. Reply header from the
  engine computer `48 6B 10`, mode + 0x40, data, CRC. Mode 01 request is one PID: `68 6A F1 01 <pid> crc`; the reply is
  `48 6B 10 41 <pid> A [B] crc`, so it decodes like the Jeep's generic replies (`Param.decode(Source.GENERIC)`).
- CRC is the J1850 CRC-8: polynomial 0x1D, start 0xFF, result inverted, over every byte before it. `68 6A F1 01 00` has CRC `17`
  (the GearWrench app's first VPW try on the Jeep carried it, see Vehicle above). `68 6A F1 03` has `CD`, `68 6A F1 04` has `9E`.
- Mode 03 (stored codes) reply: `48 6B 10 43` then up to three codes as two bytes each, padded with `00 00`, CRC; more codes come
  in more frames (no count byte, unlike CAN). Mode 04 clears them; the positive reply is `48 6B 10 44 crc`.
- GM enhanced reads (mode 22): confirmed on the truck, see "GM enhanced readings" below (physical header, rate byte, reply
  `6C F1 10 62 <hi> <lo> data.. crc`). The earlier forum-post guesses (fuel level 1155, placeholders) are gone.

Unknown (no capture of the GearWrench app on the truck is possible, so the app finds it by trying, see "Find truck link" below):
- The dongle's line-select command for J1850 VPW (the `60 05 xx 01` byte; 02, 01, 19 and 07 are the K-line, SCI, SCI and CAN values
  seen so far), whether it wants the baud frame, any keep-alive and reply-filter frames, and how it leaves the line.
- Whether the dongle wants the whole message with its CRC inside the `61 04 <len> ... 01` frame as the Jeep's generic line does (assumed
  in `SilveradoProtocol.wrap`; a probe hit proves it), or adds the CRC itself, and what it returns for a mode 03 with several frames
  (the runner reads one reply per request).
- (Answered: this truck lists no PID above 20, so no PID 42; see "Confirmed" below.)
- Whether the dongle's reply carries the `48 6b 10` header and CRC; the code takes either (`SilveradoProtocol.pidData`, `codesIn`:
  find `41 <pid>` and take the PID's standard length of data bytes after it).

**Confirmed on the owner's truck (probe log; the saved setting is `03A`).** Dongle line code 03 (J1850 VPW), variant A (no baud frame):
`60 06 00` ok, `60 05 03 01` ok, then wrapped requests, the dongle returns the engine computer's frame with header and CRC, about 75-95 ms per read:
```
TX 61 04 00 06 68 6a f1 01 00 17 01   RX 48 6b 10 41 00 bf bf b9 94 2b   supported 01-20
TX 61 04 00 06 68 6a f1 01 0c 8b 01   RX 48 6b 10 41 0c 0b 19 e5         710.25 rpm
TX 61 04 00 05 68 6a f1 03 cd 01      RX 48 6b 10 43 01 28 03 41 04 30 72 P0128 P0341 P0430
device info: 60 c9 -> 00 00 ; 60 c0 -> 77 10 2e 80 ; 60 cb -> 01
```
Supported mode 01 PIDs: 01 03 04 05 06 07 08 09 0b 0c 0d 0e 0f 10 11 13 14 15 18 19 1c 1e (bit for 20 is clear: nothing from 21 up, so no PID 42
control module voltage and no 1f run time; those tiles show "--" and are never requested). Tests: `SilveradoRealTest` feeds exactly these replies.

**Full truck test (`TruckTest`, Diagnostics, Silverado; `Protocols.allowedTruckTest`).** One run, reads only, six steps, each logged under a `==== Step n of 6` header:
1. Dongle info `60 c9`, `60 c0`, `60 c1`, `60 cb` (never `60 c8`), then `60 20`: the battery voltage at the OBD socket, answer two bytes big-endian, 1 mV per bit (vehiclebench xtool-a30m notes; the answer framing is assumed: the last two data bytes are used and the raw bytes are logged).
2. Link: the saved setting; if none, `SilveradoProbe` (03 and 04 only) and the hit is saved by the app.
3. Link setup frames, `01 00`, then the 20 and 40 masks when flagged.
4. Every supported PID (not the masks, not 01/13/1c) read 5 times about 100 ms apart, logged raw and decoded with the catalog's formula (a PID the catalog lacks is logged raw only); min/max/last table. PID 01 (bit 7 of A: check-engine light; bits 0-6: number of codes), 13 (O2 sensors present, bits 0-3 bank 1 sensors 1-4, bits 4-7 bank 2) and 1c (OBD standard) twice each.
5. Mode 03 stored codes and mode 07 pending codes, `61 04 00 05 68 6a f1 07 <crc> 01`, reply `48 6b 10 47 <codes>` laid out like mode 03; both with `ObdCodeNames`. Mode 04 is never sent.
6. `GmScan` as it is (header fallback, 1536 mode 22 reads), then `60 06 00`.
A failed step is logged and the next runs when it can (no link: steps 3-6 skipped; no PID list: step 4 skipped; lost dongle: the rest skipped); cancel stops after the frame in flight. File `truck-test-<yyyyMMdd-HHmm>.txt`: `RESULT:` line, one line per step (`Step n of 6, <name>: ok|failed|skipped|cancelled - facts`), the gauge table, `==== FULL TRACE`, the GM CSV.
`allowedTruckTest` is exactly `allowedProbe` + `allowedGmScan` + `60 20` + the wrapped mode 07 read with its CRC + a wrapped mode 01 read of any one PID with a valid CRC (needed to read every supported PID). Refused: modes 04, 14, 2e, 3b, ae, 27, 31, 34, 36, 10, 20, a0, `60 01`, `60 c8`, `60 ca`, `60 fe`, other line codes, wrong CRCs. The live list `Protocols.allowed` is unchanged (tests in `TruckTestTest`).

**Code names (`ObdCodeNames`).** SAE-generic powertrain names (P0000-P0999, common P2xxx) for the Silverado and Cayenne screens, and a separate small GM-only P1xxx table (1999-2003 GM trucks), used by the Silverado only; the Jeep keeps `SciCodeNames`.

**Scan GM values (`GmScan`, Diagnostics, Silverado, needs the saved link; `Protocols.allowedGmScan`).** GM enhanced data is mode 22
read-by-PID: physical request `6C 10 F1 22 <hi> <lo> <crc>`, answer `6C F1 10 62 <hi> <lo> <data...> <crc>`, refusal `7F 22 ...` (31/12/11), wrapped
like the mode 01 reads as `61 04 00 07 6c 10 f1 22 hh ll cc 01`. Sequence: the saved link's setup frames, the mode 01 PID 00 request, a header check
(1940 and 1155 with `6C 10 F1`; if neither gets any reply at all, not even a 7F, the same two with the functional `68 6A F1`; the header that got a reply is used),
then every PID of 1100-11FF, 1200-12FF, 1900-19FF, 1000-10FF, 1300-13FF, 2800-28FF in that order (1536 reads, 300 ms timeout each), and `60 06 00`. Stops on cancel,
Bluetooth loss or 3 unacknowledged frames. A 7F is counted as "refused", not "answered". Log `gm-scan-<yyyyMMdd-HHmm>.txt`: a `RESULT:` first line, every TX/RX with a time, then `pid,bytes,hex`.
It sends only what `allowedGmScan` lists: `60 06 00`, `60 05 03 01`/`04`, the baud frame, mode 01 PID 00, and wrapped mode 22 reads (header `6c 10 f1` or `68 6a f1`, two PID
bytes, valid CRC); never modes 04, 14, 2e, 3b, ae, 27, 31, 34, 36, 10, 20, a0, `60 01`, `60 c8`, `60 ca`, `60 fe` or other line codes. `Protocols.allowed` (live data) takes only the confirmed rate-byte reads listed below.

**Find truck link (`SilveradoProbe`, run from Diagnostics, Silverado only; Protocols.allowedProbe).** Needs the key on. Sends, with a
timestamped TX/RX log (file `silverado-probe-<date>.txt` in Downloads/JeepDash, a RESULT summary line first):
1. The dongle information requests `60 c9`, `60 c0`, `60 c1`, `60 cb` (logged only). Never `60 c8`: in XTOOL's own app it enters the dongle's boot loader ([vehiclebench xtool-a30m notes](https://github.com/v0l/vehiclebench/blob/HEAD/docs/sources/xtool-a30m.md)); `60 ca` writes firmware and `60 fe` sets a work mode.
2. For line code xx = 03 then 04 only (XTOOL's protocol table, same source: 01 KWP2000, 02 ISO 9141, 03/04 SAE J1850 VPW and PWM, 05 KW1281, 07/08/09/11/1e/21 CAN, 15-17 BMW, 1a/1b/23 DoIP, 1c CAN FD; no blind sweep, since the DoIP codes may drive pin 8 to battery voltage), two tries:
   A: `60 06 00`, `60 05 xx 01`, request. B: `60 06 00`, `60 05 xx 01`, `60 02 00 00 28 a0 00 08` (10400 baud), request.
   The request is `61 04 00 06 68 6a f1 01 00 17 01` (mode 01 PID 00), up to 1.5 s per try; `01 ff ff`, no reply or an error is a miss.
3. A hit is any answer holding `41 00` and four bytes, with or without header and CRC. It is repeated twice more, then PID 0c and
   mode 03 are read once, and the line code with its variant is saved in the `link` prefs as `silverado_link` (e.g. `03A`). The
   supported PID bitmap is decoded into the log summary. `60 06 00` ends it. It stops on cancel or Bluetooth loss.
Never sent: `60 01 ..` (pin/voltage), mode 04, mode 22, codes 01/02/07/19 or any other frame; `Protocols.allowedProbe` is an exact list
and the probe refuses anything else (tests in `SilveradoProbeTest`).

**Live link on a saved setting (`SilveradoRunner`).** `60 06 00`, `60 05 xx 01`, the baud frame if variant B, then the supported-PIDs
request (and masks 20 and 40 when listed). An answer means the line is up; then the catalog's pollable PIDs the truck said it supports are
polled with wrapped mode 01 requests. No keep-alive message is sent (VPW mode 01 needs none; add one only if the truck stops answering
mid-drive). Two misses in a row three times over count as key off and the line is set up again every 4 s. Codes: mode 03 read (two-byte
DTCs, P/C/B/U by the top two bits), and mode 04 clear only from the Codes screen after confirmation with engine speed read as 0.

Rules kept: `Protocols.allowed` takes the mode 01 (one PID) and mode 03 VPW reads, each with a correct CRC, the `60 05 xx 01` candidate
line frames and the one baud frame, and the wrapped rate-byte mode 22 reads below (`61 04 00 08 6c 10 f1 22 hh ll 01 crc 01`, valid CRC,
PID in the catalog's confirmed GM list; nothing else of mode 22: no other PID, no functional header, no read without the rate byte).
The pending-codes read (mode 07, exactly `61 04 00 05 68 6a f1 07 b9 01`) has its own check, `Protocols.allowedPending`, and is sent only by
the Codes screen when mode 03 found nothing or failed (the list then shows those codes marked "(pending)"); `allowedWrite` adds only the mode 04 clear, as on the Jeep. Without a saved setting the link does not
connect for the Silverado (status "Silverado link: run Diagnostics > Find truck link").

**GM mode 22 on the truck (scan of 2026-12-11 22:05).** Every two-byte read `6c 10 f1 22 hh ll crc` (1536 PIDs in
1000-13ff, 1900-19ff, 2800-28ff) came back `6c f1 10 7f 22 hh ll 12` (sub-function not supported / invalid format), so the
PCM hears the physical header but wants another format. GM's own tools add a "data rate" byte `01` (`22 hh ll 01`), and forum
reports say many PIDs answer 7F 12 without it; since then the scan tries each header first with that byte, then without,
and uses the first form that gets a `62` answer. Between replies the dongle also passed on broadcast Class 2 traffic, e.g.
`88 83 10 0a <counter>` (a rising 16-bit counter from the PCM), `88 4b 10 11 <x>`, `88 25 29 07 00`, and `08 ff <node> 03`
node-alive frames from 29, 40, 58, 60, 98, a0, a1; logged, not decoded yet.

### GM enhanced readings (confirmed 2026-12-11, `SilveradoCatalog`)

Request, as GM's own tools send it, physical header plus the trailing "data rate" byte: `6c 10 f1 22 hh ll 01 crc`, wrapped
`61 04 00 08 6c 10 f1 22 hh ll 01 crc 01` (trans temp: `61 04 00 08 6c 10 f1 22 19 40 01 ec 01`). The truck answers
`6c f1 10 62 hh ll data.. crc` (a refusal is `6c f1 10 7f 22 hh ll 12|31`). The same read without the rate byte, or with the functional
header, came back 7F. Formulas are from the PcmHammer / UniversalPatcher parameter files (`Parameters.Standard.xml`, P01/P59 VPW), checked
against the real values in the log. The live dash reads a value only while it is on screen; slow ones about every 2.5 s, trans temp, target AFR,
injector pulse, IAC and the GM trims about every second, knock and gear every round.

| id | PID | bytes | formula | log reply -> value |
|---|---|---|---|---|
| trans_temp | 1940 | 1 | (A - 40) C, shown in F | 7a -> 82 C = 179.6 F |
| knock_retard | 11A6 | 1 | A x 0.0879 degrees | 00 -> 0 |
| ign_volts | 1141 | 1 | A / 10 V | 89 -> 13.7 |
| oil_press | 115C | 1 | (A x 4.326 - 110.313) kPa, shown in psi (not under 0) | 39 -> 136.3 kPa = 19.8 psi |
| gear_gm | 199A | 1 | A (current gear) | 01 -> 1 |
| fuel_level | 132A | 2 | (A x 256 + B) / 100 % | 189b -> 63.0 % |
| run_time_gm | 11A1 | 2 | (A x 256 + B) / 60 min | 0347 -> 14 min |
| target_afr | 119E | 1 | A / 10 | 92 -> 14.6 |
| baro_gm | 119D | 1 | (A + 28) / 2.71 kPa | f8 -> 101.8 |
| inj_pw_r | 125B | 2 | (A x 256 + B) / 65.535 ms | 010a -> 4.06 ms |
| maf_hz | 1250 | 2 | (A x 256 + B) / 2.048 Hz | 135b -> 2419 Hz |
| iac_desired | 12F7 | 1 | A counts | 1e -> 30 |
| loop_status | 1105 | 1 | bit 0: 1 = closed loop, 0 = open (tile shows CLOSED / OPEN) | 3f -> closed |
| ltft_b1_gm / ltft_b2_gm | 120B / 123A | 1 | (A - 128) / 1.28 % | 93 -> 14.8, 8d -> 10.2 |

Not in the table: TCC slip 1991 answers (`15 d8`) but has no known scaling, so the TCC SLIP tile stays the one worked out from rpm and
speed; cam retard 115E did not answer. The Gear tile reads gear_gm and uses it when it is there, else the gear worked out from rpm and speed.
Fuel level and oil pressure are still to be checked against the dash gauges.

### Other modules' frames between answers, and the retry

The dongle hands back whatever frame it sees, so a request is sometimes answered by an unrelated Class 2 broadcast: `88 25 29 07 00 97`,
`88 4b 10 11 22 ab`, `88 83 10 0a ba ce b2`, `08 ff 60 03 73`, `e8 ff 10 03 b3`, `28 ff 40 06 07 0b 0b 83` and similar. In the 2026-12-11 full test this
gave about 20 % "no usable answer" in step 4 and the failed mode 03 read (`TX ... 68 6a f1 03 cd 01` -> `RX 88 25 29 07 00 97`).
`SilveradoProtocol.isExpectedReply` says whether a reply is the answer to a request (`48 6b 10 <mode+40|7f>`, or `6c f1 10 62|7f` for mode 22). When it is
not, `SilveradoRunner`, `TruckTest` and `GmScan` log it and send the same request again, 3 tries in all. Such a frame is not an answer and not a miss:
only no reply at all counts toward the 5-miss key-off.


## Release 4 reads (docs/sci-decode-3.md)

| purpose | inner request | reply | notes |
|---|---|---|---|
| governor pressure target / actual | `14 53` / `14 54` | `14 <id> <byte>` | raw counts 0 to 255 (psi slope unknown); slow speed, one a second while a governor gauge is on screen, slower for the drive log (docs/trans-log.md); in `Protocols.EXTRA_READS` |
| transmission temperature | `14 25` | `14 25 <byte>` | A - 64 C; same reads as above; in `Protocols.EXTRA_READS` |
| one byte of flash | `61 04 00 04 26 <bank> <hi> <lo> 01`, bank 0 to 3 | `hi hi lo lo value` (seen on the car), or `26 bank hi lo value`, or `bank hi lo value` | only for "Check computer matches backup", engine off; `Protocols.allowedFlashRead`, not part of `allowed()`; bank 0F (RAM) is not allowed |
