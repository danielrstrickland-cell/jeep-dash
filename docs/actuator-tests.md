# Engine tests (diagnosis only)

The owner asked on 2026-12-11 for the dash to run the engine computer's own diagnostic tests, like the
GearWrench app's special functions, for diagnosis only and with safeties. Nothing here writes the engine
computer's memory. `ActuatorTests.isTestFrame` passes only the start and release frames listed below.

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
