# Trans temp and governor pressure in every drive log

Added Dec 30 2026 (`core/TransLog`). Drive log columns: `trans_temp` (F), `gov_target` and `gov_actual` (raw counts).
`gov_error` (target less actual) is filled only when both were read within 1.5 s, so mostly while a governor gauge is on screen.

## Requests

Read from both programs' code (command 14: ids 01 to 3f through a RAM pointer table, 40 up through handlers). Not yet
tried on the car.

| request | meaning | 5.9 (56041519AE) | Ram (56040273AG) |
|---|---|---|---|
| `14 25` | fluid temperature, A - 64 C | `$4A0` | `$74B` |
| `14 53` | governor pressure asked for | `$48B` | `$72F` |
| `14 54` | governor pressure measured, less the sensor's zero | `$48A` | `$72E` |
| `14 52` | the sensor's zero (not read) | `$81F` | `$B2C` |

Measured is (sensor less zero) times a gain near 1 that depends on fluid temperature: 5.9 at 0x24238, Ram at 0x24D18. The loop error is `$48B - $48A` (0x24276).

The temperature is the sensor's: `$49F` through curve 0xA36A (Ram `$56` through 0x9CFD). With a sensor fault stored the
computer uses coolant or a fixed value instead. The Dec 17 sniff files show it moving apart from coolant. The two programs'
curves differ: for the same signal the Ram's figure is about 17 F higher.

## F4 ids do not carry over to the Ram

In the Ram program byte f4 selects a different table (0xC912) that the engine computer fills as a stored snapshot
(0x14DB8). Live rpm is `f3 37 38` or `f8 75 76` there, not `f4 0a 0b`. So on the Ram every gauge that reads F4 (rpm, speed,
MAP, spark, trims and the rest) needs its own id list before its numbers mean anything. Only the reads above were matched.

## Cost

One read every 3 s above 900 rpm (actual, target, actual, temperature), only the temperature every 10 s below that,
nothing while cranking, engine off or in the hot stall watch. No answer: the columns stay empty, and after three in a row
the reads rest for a minute. `TransLogTest` drives the real scheduler with and without it and prints the difference.
