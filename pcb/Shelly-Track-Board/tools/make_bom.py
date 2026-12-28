# Writes Shelly-Track-Board-BOM.csv: the schematic's parts, exported by kicad-cli, then the mounting
# hardware, which the schematic does not hold (its mounting holes are left out of the BOM).
# Run it with any Python after make_board.py:
#   python make_bom.py
# Written 2026-12-28, when the owner asked for the standoffs in the CSV as well as the parts document.

import csv, os, subprocess

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.dirname(HERE)
NAME = "Shelly-Track-Board"
CLI = os.path.join(os.environ["LOCALAPPDATA"], "Programs", "KiCad", "10.0", "bin", "kicad-cli.exe")
BOM = os.path.join(OUT, NAME + "-BOM.csv")

# Refs, Value, Manufacturer, Part number, Footprint, Qty: the same columns as the export.
HARDWARE = [
  ("H1-H4", "M3 x 10mm standoff, F-F, aluminum", "Keystone", "24433", "", "4"),
  ("H1-H4", "M3 x 6mm pan head screw, stainless", "McMaster-Carr", "92000A116", "", "8"),
]

subprocess.run([CLI, "sch", "export", "bom",
                "--fields", "Reference,Value,Manufacturer,MPN,Footprint,${QUANTITY}",
                "--labels", "Refs,Value,Manufacturer,Part number,Footprint,Qty",
                "--group-by", "Value,MPN,Footprint",
                "--ref-range-delimiter", "-",
                "--exclude-dnp",
                "-o", BOM, os.path.join(OUT, NAME + ".kicad_sch")], check=True)

with open(BOM, newline="", encoding="utf-8") as f:
  rows = list(csv.reader(f))
rows += [list(h) for h in HARDWARE]
with open(BOM, "w", newline="", encoding="utf-8") as f:
  csv.writer(f, quoting=csv.QUOTE_ALL, lineterminator="\n").writerows(rows)
print("wrote", BOM, len(rows) - 1, "lines")
