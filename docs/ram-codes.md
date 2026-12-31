# Trouble codes on the Ram computer (56040273AG)

Status: traced in the Ram program and run in an emulator (its own command and fault routines, byte for byte). **Not tried on a live computer yet.**

## What the program does with each command
| sent | answer in the emulator | used |
|---|---|---|
| `10` (the 5.9's list) | always `10 fd fe 0b`, with no codes and with three stored | no: must never be read as "no codes". `SciCodes.parse` refuses it |
| `32` (its own list) | `32`, two bytes per code (the P number), `fe fe`, sum | **no**: it sets $A93.10, and routine 2F3BE then writes the codes to EEPROM (8EA8, 8EB8 and on) |
| `33` (pending) | `33`, two bytes per code, `fe fe`, sum. `33 17 56 fe fe 9c` = P1756 | yes. No EEPROM write asked for, only its own stream counters change |
| `26 0f hi lo` (one byte of memory) | `26 0f hi lo value` | yes. Nothing written |

A generic scan tool's mode 03 and mode 01 PID 01 set the same $A93.10 as `32`.

## What the dash reads (`RamCodes`)
1. $B9A to $BA1, the last eight stored fault numbers, newest first, then the first byte again. If it changed, a code set meanwhile: read once more.
2. Only when all eight are used: $B5A to $B79, one bit for every stored fault, so older ones are not lost.
3. `33`, the pending ones: seen once, not set yet. P1756 needs two trips, so on a first drive it shows only here although the failsafe is already on.

Any byte of step 1 missing: no list, and the screen says the computer did not answer. Step 2 or 3 missing: the list, with a line saying what did not come back.
Clearing stays refused on the Ram. Everything goes at the slow speed. About 10 short reads, 42 when the list is full.

Known limit: a code that dropped off a full list and outlives the others (erased after 40 warm-ups) would be missed until the list is full again.

## Numbers and names
The program's table at flash 0x2341 gives each fault number its P number. The 5.9 has other meanings for several numbers (16 is injector 3 there, P0037 on the Ram), so
Ram codes are kept as 0x10000 + number, pending ones as 0x20000 + P number, also in the history. A name is given only for the 152 faults a routine of the program can set. The other
70 show the P number, "Meaning not confirmed" and the raw number. P1740 has two numbers (D3 no rpm drop at the 3-4 shift, E7 converter clutch does not lock); a pending P1740 names both.

## Notes on the screen
- Governor P1756, P1757, P1762, P1763, P1764: pressure loop off, solenoid fixed. P0748, P0753, P0743, P1765: transmission relay off.
- Likely in this Jeep (inferred, to be checked on the first read): P1495, P1494, P0442, P0455, P0456, P1486 (no leak pump test on the 5.9 computer), P1687 (cluster messages), P1596 (cruise
  button voltages), P0031, P0032, P0037, P0038 (only if the O2 heaters are not on the Ram's heater pins; P0031 and P0032 also put it in open loop and wipe the learned fuel).
