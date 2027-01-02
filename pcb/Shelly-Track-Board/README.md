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

- 204 x 107.7 mm (version 1.2, 2027-01-02; 1.1 was 200 x 108 mm and 1.0 was 172 x 100 mm), 2 layers, 1.6 mm FR4, **2 oz copper** (say so on the order: the Gerbers don't carry it), HASL, any colour.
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
| [OSH Park](https://oshpark.com) | US | About $5 per square inch for three boards: about $170 for three of this board. No import paperwork. Check that 2 oz copper at 1.6 mm is offered. |
| [Aisler](https://aisler.net) | Germany | Mid-priced, quick to Europe. |

Prices are approximate, as of 2026-12-28; check each maker's quote.

## Mounting

**On a DIN rail:** the board slides into a Gaurang PHCR-200 carrier (108 mm wide, 200 mm profile) and needs no screws or
standoffs. From the maker's drawing, its grooves are 108.0 mm apart and 1.5 mm deep, for a 1.6 mm board, and the profile is the
board's length less 4.5 mm. The assembled carrier takes about 208 mm of rail. The copper stops at least 3 mm from every edge.

**On a panel:** the holes are 5 mm in from each corner, 194 x 97.7 mm apart.

The four 3.2 mm holes take four M3 female-female hex standoffs, 10 mm aluminum (Keystone 24433), with eight
M3 x 6 mm pan head screws (McMaster-Carr 92000A116), one above and one below each standoff. `documents/Shelly-RGBWW-Track-Board-Drilling-Template.pdf`
marks the holes at full size.

## Wiring

- **J1 PSU IN** (bottom left): `+` and `-` of the motor supply, 12 to 24 V DC, 10 A.
- **J2 SHELLY PWR** (bottom middle, beside J3): `GND` and `+` to the Shelly's `⊥` and `+` terminals.
- **J3 SHELLY OUTPUTS** (bottom middle): O1 to O5 to the Shelly's O1 to O5.
- **J4 to J8, TRACK 1 to 5** (top): `+` to the outer rails, `C` to the center rail.

All the trains' current comes back through J2's GND and J1's `-`, so keep those two wires short.

## Fuse ratings

Printed on the board beside each fuse and in the lower right corner.

- **F1 to F5** (one per track): 3 A ATO blade, Littelfuse 0287003.PXCN. Never above 5 A (0287005.PXCN): each
  Shelly output is rated 6 A.
- **F6** (main): 10 A ATO blade, Littelfuse 0287010.PXCN, and no larger: the power supply is rated 10 A
  (2026-12-30; it was 15 A). Keep all the trains together to about 7.5 A, as a blade fuse should not carry more
  than about 75% of its rating for long.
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

## Reliability

The Shelly should be dependable hardware, but it is built for LED lighting, not motors. How it handles motors, and
the Hubitat driver, which has not yet run on a real Shelly, are the two unknowns. These notes are from general
knowledge, not tests.

In its favour:

- **Shelly's Pro line.** It mounts on a DIN rail and is made for permanent installs, not a plug-in gadget.
- **No Wi-Fi needed.** Connect it by its Ethernet port with a fixed IP address, so the hub's control does not depend
  on Wi-Fi.
- **The safety off is in the Shelly.** Each output turns itself off after the Safety off time, and every output
  starts off after a power cut, so a hub or network failure cannot leave a train running all night.
- **It protects itself.** It cuts an output on overcurrent, overtemperature or overpower. The fuses on the board back
  that up.

What could cause trouble:

- **Motors are not what it is designed for.** A motor's starting surge, or a stalled train, can trip its overcurrent
  protection and switch that output off. That is safe, but it can be a nuisance. The Shelly may also report an
  unsupported-load error on some motors, so test one train before wiring all five.
- **Heat.** Several outputs running near their rating in a closed box may trigger its overtemperature cut-off. Leave
  room around it for air, and keep each track well under its 6 A rating; the 3 A fuses already do that.
- **Motor whine.** At low levels, the switching frequency it uses to set the level (PWM) can make motors hum. The
  driver's High-frequency PWM setting may help; try it on one track first.
- **Firmware updates.** An update could change how the Shelly answers the hub. Turn off automatic updates, and check
  the hub's log after any manual one.
- **The driver.** It has not yet run on a real Shelly, and that is the biggest unknown today.

Before trusting it unattended:

1. Run one train for an hour while watching the hub's log and the track's current reading.
2. Check the Safety off: set it to a few minutes, turn a track on, unplug the hub, and confirm the track goes off.
3. Check each output with a meter before connecting track.

## Checks (2026-12-28, 2026-12-30, and again 2027-01-02 for version 1.2)

ERC: 0 errors, 0 warnings. DRC: 0 violations, 0 unconnected pads, 0 schematic parity issues. The wire openings
of every terminal block face the nearest board edge (checked in KiCad's 3D view).
