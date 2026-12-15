# Engine tests (diagnosis only)

The owner asked on 2026-12-11 for the dash to run the engine computer's own diagnostic tests, like the
GearWrench app's special functions, for diagnosis only and with safeties. Nothing in the tests below writes the engine
computer's memory. `ActuatorTests.isTestFrame` passes only the start and release frames listed below. Release 5 adds
the separate engine tools (end of this file).

## Where the commands come from
Disassembly of the owner's engine computer (JTEC 56041519AE, stock flash read of 2026-11-24), checked
against the open-source ChryslerScanner project's SCI notes.

- SCI command dispatcher at 0x0C958: command byte minus 0x10 indexes a parameter-count table (0xEDD8) and a
  jump table (0xEDFF) for commands 10 to 36. Unsupported commands go to 0xCE96.
- **13 xx** (handler 0xCF20, mode table 0xF3E7): the DRB actuator tests. The crank-pulse flag (RAM $D3 bit
  0x10, set in the crank interrupt at 0x2A2F2) stops any running test, so these are engine-off only. 13 00
  stops. Answer `13 <mode> <mode>` running, a different second byte when the mode is not available.
- **25 ii vv** (handler 0xD5F0): running overrides. vv 00 hands the output back, 01 on, 02 off. A refused
  request is answered with the complement of vv. Each override has a timeout the computer counts down itself.
  - ii 01: purge solenoid (01 = fully open, 02 = shut).
  - ii 05 to 0c: injectors 1 to 8 (02 = off). The computer's own check (0xDD42), run on every pass, needs
    coolant between two calibration limits (raw 0x92 to 0xAE, about 180 to 230 F), the vehicle stopped and the
    engine running. Short timeout, so the dash asks again on every pass.
- 17 (erase codes) and 18 also refuse while the engine turns. 19 sets idle speed (not used).

## Tests in the dash
| Test | Start | Release | When | Limit |
|---|---|---|---|---|
| Cylinder N injector off (N = 1-8) | `25 (04+N) 02` | `25 (04+N) 00` | warm idle, Park | 10 s |
| Purge held shut | `25 01 02` | `25 01 00` | warm idle, Park | 10 s |
| Purge fully open | `25 01 01` | `25 01 00` | warm idle, Park | 10 s |
| Purge click | `13 0b` | `13 00` | key on, engine off | 5 s |
| Idle air motor | `13 07` | `13 00` | key on, engine off | 5 s |
| Fuel pump relay | `13 33` | `13 00` | key on, engine off | 10 s |

Frames go out as `61 04 00 <len> <bytes> 01` at 7812.5 baud (`SCI_SLOW` first), like the code clear.

## The dash's own safeties (on top of the computer's)
Before: readings answering, 0 mph; running tests also need Park confirmed on screen, 500-1300 rpm and
coolant 175-230 F over three passes; engine-off tests need 0 rpm. During: stop on Stop, time up, rpm under
500 or over 1500, coolant over 235 F, the Jeep moving, the engine turning (engine-off tests), or two missed
readings. The release is always sent (up to three times), also when a start went unanswered.

Not yet confirmed on the Jeep: the override timeout length, and that the dongle passes 3-byte `25` frames.

## Engine tools (release 5, 2026-12-15): the first writes
Built at the owner's request ("build all of it"), approved to build; every real send still needs a matching backup check
in the key cycle and the owner's go on a prompt each time. Code: `EngineTools`, `ToolGate`, `ToolRun`, `PollRunner.runTool`,
`Protocols.allowedTools`. Decode: `sci-decode-2.md` sections 3 (19), 4 (23) and 6 (13).

| Tool | Frame(s) | Effect | Ends | When |
|---|---|---|---|---|
| Set idle 600-1100 rpm | `19 n`, n = rpm/8 (75..137; 850 rpm = `19 6A` = 848) | `$121` = n*64, flag `$12D` bit 20, timeout `$347` = 64 passes | the dash stops asking; the computer reverts after 64 passes and at key-off. There is NO release command in the decode, so Give back = stop asking | warm idle 175-230F, Park, 0 mph, 500-1300 rpm; held 60 s, asked again every reading pass |
| Reset learned fuel trims | `23 02` | clears `$285`, `$287` and the 0x8901-0x8938 adaptive block | once | engine off, key on, 0 mph |
| Reset idle-air learn | `23 03` | `$811` = cal 0x0815, `$810` bit 08 | once | engine off, key on, 0 mph |
| ASD relay | `13 0A` | the ASD relay output | `13 00`, 8 s | key on, engine off |
| Coil outputs 1-5 | `13 01`, `13 02`, `13 03`, `13 23`, `13 24` | one coil output each (physical labels need a bench check) | `13 00`, 6 s | key on, engine off |

Before any reset the dash saves LTFT (F4 2b), the idle-air steps (F4 37, 3e) and its trim-cell map to
`Jeep engine-tool-<date>-<tool>-before.csv`; it reads the values again after and keeps both in the full log
`Jeep engine-tool-<date>-<tool>.csv` (vehicle column, every frame sent with the reply, every reading).

Never sent, from any path: `24` (queues an EEPROM write), `28`, `29` (RAM writes), `2C` (the seed-key unlock for 28/29) and `23`
with any sub-function other than 02 and 03 (`23 01` is the broad clear). The tool frames are in `Protocols.allowedTools`
only; live data, the scans and the probes can never send them (tests in `Release5Test`). The code clear that the GearWrench app
sends ends with `23 01` (`SciCodes.CLEAR_ALL`); that existing frame stays on its own list (`allowedWrite`) and the tools
runner cannot send it.

Skipped: SCI `25 12` (the O2 heater / `$89A` toggle). The decode lists it as an override with no engine-off guard and no
confirmed meaning, so it is not offered. The 13 modes 08 (fan) and 09 (A/C) are not offered either (the fan is not PCM controlled).

Not yet confirmed on the Jeep: that the dongle passes `19`, `23` and `13 0A/01/02/03/23/24` frames; what the reply to `19` and
`23 xx` looks like (the dash treats an echo of the command byte as taken, a lone `00` or `01` as refused, and logs every reply);
how long 64 passes lasts, so how soon an idle hold lets go after the dash stops asking.
