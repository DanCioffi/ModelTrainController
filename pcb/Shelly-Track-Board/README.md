# Shelly Pro RGBWW PM track board

A KiCad 10 project for the board between a Shelly Pro RGBWW PM (Lights x5 profile) and five tracks. The
Shelly switches each track's center rail to ground with PWM; the outer rails sit at the supply's +. Each
track has a fuse, a flyback diode across the motor, and a green LED that is lit while the track has power.

| File | What it is |
| --- | --- |
| `Shelly-Track-Board.kicad_pro`, `.kicad_sch`, `.kicad_pcb` | The KiCad project. Open the `.kicad_pro`. |
| `Shelly-Track-Board-Gerbers.zip` | What a board maker needs: copper, mask, silkscreen, outline and drill files. |
| `gerbers/` | The same files, unzipped. |
| `Shelly-Track-Board-BOM.csv` | Parts list: the schematic's parts, then the mounting hardware. |
| `documents/Shelly-RGBWW-Track-Board-Parts-and-Notes.docx`, `.pdf` | The full parts list, mounting hardware included, with all these notes. |
| `documents/Shelly-RGBWW-Track-Board-Drilling-Template.pdf` | Full-size template for drilling the four mounting holes. |
| `Shelly-Track-Board-Schematic.pdf`, `-Top.pdf`, `-Bottom.pdf` | Printable schematic and copper layers. |
| `tools/make_board.py` | Makes the schematic and board. Run it with KiCad's Python, then refill zones and export. |
| `tools/make_drill_template.py` | Makes the drilling template from the board's hole positions. Run it with KiCad's Python. |
| `tools/make_bom.py` | Makes the BOM CSV: exports the schematic's parts and adds the standoffs and screws. |

## Ordering the board

- 172 x 100 mm, 2 layers, 1.6 mm FR4, **2 oz copper** (say so on the order: the Gerbers don't carry it), HASL, any colour.
- Upload `Shelly-Track-Board-Gerbers.zip`.
- The fuse holders' datasheet lists mounting for 1.5 mm and 2.5 mm boards. A standard 1.6 mm board should be
  the 1.5 mm case, but check one holder's locking peg in the first board before soldering all six.

### Board makers

JLCPCB or PCBWay will usually cost least. Compare full prices, with shipping and import duty: from China they
can cost more than the boards.

| Maker | Country | Notes |
| --- | --- | --- |
| [JLCPCB](https://jlcpcb.com) | China | Usually the cheapest. Its lowest intro price covers boards up to 100 x 100 mm only, and 2 oz copper costs extra. |
| [PCBWay](https://www.pcbway.com) | China | Prices close to JLCPCB. A good choice for 2 oz copper. |
| [OSH Park](https://oshpark.com) | US | About $5 per square inch for three boards: about $130 for three of this board. No import paperwork. Check that 2 oz copper at 1.6 mm is offered. |
| [Aisler](https://aisler.net) | Germany | Mid-priced, quick to Europe. |

Prices are approximate, as of 2026-12-28; check each maker's quote.

## Mounting

The four 3.2 mm holes take four M3 female-female hex standoffs, 10 mm aluminum (Keystone 24433), with eight
M3 x 6 mm pan head screws (McMaster-Carr 92000A116), one above and one below each standoff. `documents/Shelly-RGBWW-Track-Board-Drilling-Template.pdf`
marks the holes at full size.

## Wiring

- **J1 PSU IN** (bottom left): `+` and `-` of the motor supply, 12 to 24 V DC, about 10 A for four trains.
- **J2 SHELLY PWR** (bottom middle, beside J3): `GND` and `+` to the Shelly's `⊥` and `+` terminals.
- **J3 SHELLY OUTPUTS** (bottom middle): O1 to O5 to the Shelly's O1 to O5.
- **J4 to J8, TRACK 1 to 5** (top): `+` to the outer rails, `C` to the center rail.

All the trains' current comes back through J2's GND and J1's `-`, so keep those two wires short.

## Fuse ratings

Printed on the board beside each fuse and in the lower right corner.

- **F1 to F5** (one per track): 3 A ATO blade, Littelfuse 0287003.PXCN. Never above 5 A (0287005.PXCN): each
  Shelly output is rated 6 A.
- **F6** (main): 15 A ATO blade, Littelfuse 0287015.PXCN, and no larger: the Shelly is rated 16 A in all.
- Off the board, the mains hot line to the power supply takes a 3 to 5 A time-delay 10 x 38 mm fuse.

## Track current and the Motor Control tiles

The Shelly measures each output's current, so no ammeter is needed per track. The Shelly RGBWW driver (1.2) shows it in two places:

- **The Shelly's own device:** `current1` to `current5` in amps, `trackCurrents` (one line naming each track),
  the total as `amperage`, and the supply `voltage`.
- **Each Motor Control - Track n device:** its own output's current as `amperage`. These devices run on the
  Model Train Controller Channel driver, which Hubitat Package Manager installs with the app.

The app (2.3.2) puts a Motor Control tile for each of these devices on the dashboards. It is two tiles high
and shows the output's switch, a level slider, and its current in amps, updated every 5 seconds. It works the
device directly, as a Dimmer tile does: on starts the track's run, and off or 0 stops it.

To set it up after updating:

1. On the Shelly's device page, press **Recreate Channels**. This remakes the five output devices on the new driver.
2. In the app, give each track its new output device again.
3. Press **Done**. The app adds the new tiles below everything already on each dashboard.

The app never removes a tile, so delete any old Dimmer tiles for these devices by hand. Use the current readings
to choose a track's fuse: a train that draws close to 3 A while running normally needs the 5 A fuse.

## Checks (2026-12-28)

ERC: 0 errors, 0 warnings. DRC: 0 violations, 0 unconnected pads, 0 schematic parity issues. The wire openings
of every terminal block face the nearest board edge (checked in KiCad's 3D view).
