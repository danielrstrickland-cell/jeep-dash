# Live data on the Ram computer (56040273AG)

Status: traced in the Ram program's code, each id run through its fast-mode reader in an emulator. **Not tried on a live computer yet.**

## Why it is needed
The dash reads most values as `f4 <id>` in the fast mode. On the Jeep 5.9 computer (56041519AE) page F4 is the live table. In the
Ram program page F4 (table 0xC912) is a stored snapshot; the live table is page **F3** (0xC734). Command 14 ids 25/53/54 (trans temp,
governor pressure, docs/trans-log.md) mean the same on both and are unchanged.

## Telling the computers apart (`EngineComputer`)
Two bytes of the part number in flash, read with SCI 26 (a read; the handler has no engine-running check in either program):

| address | 5.9 | Ram |
|---|---|---|
| 0x2741, 0x2742 | **15 19** | 00 00 |
| 0x1002, 0x1003 | 00 06 | **02 73** |

The Ram tune files keep the part number. On Auto it is read once per connection, right after the first answer and before that answer is
shown, and again after 60 s or more of silence (a swap means key off). Two reads on a 5.9, three on a Ram. No answer after three tries: the computer
found last time. Another part number: read like the 5.9, as before. Settings > Car and connection > Computer in the Jeep fixes it by hand.
On the 5.9 every other frame is the same, in the same order (`EngineComputerTest`).

## The ids (`RamLive`)
| value | F3 id | variable | scale |
|---|---|---|---|
| rpm | 37 38 | $64 | /8 |
| speed | 79 7a | $1A5 | /64 mph |
| MAP, barometer | 28, 29 | $84, $B04 | counts, same as the 5.9 (its PID 0B: x105/256 kPa) |
| MAP volts | 27 | $4C | 5/255 V |
| spark | 5a | $684 | signed /2 deg |
| short, long trim (bank 1) | 89, 8b | $40D, $401 | signed, 100/384 % |
| coolant, intake air | 41, 45 | $91, $90 | C + 64 |
| coolant, intake sensor volts | 40, 44 | $56A, $56B | 5/255 V |
| throttle, learned minimum | 2c, 2d | $38, $B03 | same counts |
| target idle | 39 3a | $186 | /8 |
| idle motor actual, asked | 63, 62 | $B1C, $976 | steps |
| battery, charge target | 58, 57 | $20F, $561 | V x 16 (its 10.5 V limit is stored as 168) |
| battery temp | 47 | $563 | C + 64 |
| O2 front, rear (bank 1) | 50, 52 | $3E, $42 | 5/255 V |

## Left blank on the Ram
Engine load, time since start, closed-loop timer, fuel sender volts, knock sensor volts (no variable traced that means the same); injector ms (the variable is
$44E at F3 85 86, but the length of one count is only inferred), so fuel flow, mpg and duty from it are blank too; fuel trim cell (F3 8d is numbered 0 to 21,
another grid, and filing it would mix with the 5.9's learned trim map); misfire counts and the switch byte (2e, 2f, 1a 01 mean something else there). Stored and
pending codes are read their own way, docs/ram-codes.md. Clearing codes, engine tests, engine tools, the value scan, the Lab and the sniff are refused on the Ram.

## Fuel trim scale: 0.26 % a count on both
Both programs multiply fuel by 1 + count/384 and both convert to PID 06/07 with the same constant (0x5500; 5.9 at 13E44 and 1DE1E, Ram at 1D66E), which is 0.26 % a
count. Up to dash-403 the dash showed the 5.9 at 0.196 %, so older logs and notes are 25 % small (x 1.33 puts them right); now both are 0.26 %.
`core/TrimScale` converts what was saved before: logs by the number itself (an old one is a whole number of 0.196 steps, all 43,350 trims in 12 real
logs were), averages by a mark in each store ("j2" lines, "scale 2", "normal-readings 2", "code-snapshots 2"). Originals: the same preference
name plus `_before_trim_fix`, and `code_snapshots.txt_before_trim_fix`. A drive kept by dash-403 on the Ram would be converted wrongly; none exists.

## Drive log
A Jeep drive log ends with a `computer` column: 56041519 or 56040273, empty until told.
