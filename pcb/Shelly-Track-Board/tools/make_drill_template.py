# Makes documents/Shelly-RGBWW-Track-Board-Drilling-Template.pdf: a full-size paper template for drilling
# the four mounting holes in whatever the board stands on. The hole positions are read from the board
# file, so a change of layout is a fresh run of this after make_board.py:
#   "%LOCALAPPDATA%\Programs\KiCad\10.0\bin\python.exe" make_drill_template.py
# Written 2026-12-28 at the owner's request. Edge prints the page, as nothing else here makes a PDF at
# true size; the 100 mm bar on the page is there to check the printer did not scale it.

import os, subprocess, tempfile, time
import pcbnew

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.dirname(HERE)
REPO = os.path.dirname(os.path.dirname(OUT))
PDF = os.path.join(REPO, "documents", "Shelly-RGBWW-Track-Board-Drilling-Template.pdf")
PNG = PDF[:-4] + ".png"
EDGE = [p for p in (os.path.expandvars(r"%ProgramFiles(x86)%\Microsoft\Edge\Application\msedge.exe"),
                    os.path.expandvars(r"%ProgramFiles%\Microsoft\Edge\Application\msedge.exe"))
        if os.path.exists(p)][0]

DRILL = 3.4      # mm: a clearance hole for an M3 screw into the standoff below the board

board = pcbnew.LoadBoard(os.path.join(OUT, "Shelly-Track-Board.kicad_pcb"))
# The outline's own line ends, not its bounding box, which counts the line's width.
pts = []
for d in board.GetDrawings():
  if d.GetLayer() == pcbnew.Edge_Cuts:
    pts += [d.GetStart(), d.GetEnd()]
X0, Y0 = pcbnew.ToMM(min(v.x for v in pts)), pcbnew.ToMM(min(v.y for v in pts))
W = round(pcbnew.ToMM(max(v.x for v in pts)) - X0, 2)
H = round(pcbnew.ToMM(max(v.y for v in pts)) - Y0, 2)
holes = sorted((fp.GetReference(), round(pcbnew.ToMM(fp.GetPosition().x) - X0, 2),
                round(pcbnew.ToMM(fp.GetPosition().y) - Y0, 2))
               for fp in board.GetFootprints() if fp.GetReference().startswith("H"))
assert len(holes) == 4, holes

# Page: US Letter landscape, 279.4 x 215.9 mm. The board sits with its top-left corner at (OX, OY).
PW, PH = 279.4, 215.9
OX, OY = (PW - W) / 2, 52.0

def t(x, y, s, size=3.2, anchor="start", weight="normal"):
  return '<text x="%.2f" y="%.2f" font-size="%.2f" text-anchor="%s" font-weight="%s">%s</text>' % (
    x, y, size, anchor, weight, s)

svg = []
svg.append(t(PW / 2, 14, "SHELLY PRO RGBWW TRACK BOARD 1.2 - DRILLING TEMPLATE", 5.5, "middle", "bold"))
svg.append(t(PW / 2, 21, "Print at 100% (Actual size), not Fit to page. The bar below must measure 100 mm.", 3.4, "middle"))
svg.append(t(PW / 2, 27, "Tape it down, centre-punch each cross, drill %.1f mm for M3 screws. Seen from above, parts side up." % DRILL, 3.4, "middle"))
# 100 mm check bar
bx, by = PW / 2 - 50, 34
svg.append('<rect x="%.2f" y="%.2f" width="100" height="3" fill="black"/>' % (bx, by))
for i in range(0, 101, 10):
  svg.append('<line x1="%.2f" y1="%.2f" x2="%.2f" y2="%.2f" stroke="black" stroke-width="0.25"/>' % (bx + i, by - 1.5, bx + i, by + 4.5))
svg.append(t(bx - 2, by + 2.6, "0", 3, "end"))
svg.append(t(bx + 102, by + 2.6, "100 mm", 3))
# board outline
svg.append('<rect x="%.2f" y="%.2f" width="%.2f" height="%.2f" fill="none" stroke="black" stroke-width="0.3" stroke-dasharray="3 1.5"/>' % (OX, OY, W, H))
svg.append(t(OX + W / 2, OY + 6, "TOP EDGE: TRACK 1-5 TERMINALS", 3, "middle"))
svg.append(t(OX + W / 2, OY + H - 3, "BOTTOM EDGE: PSU IN, SHELLY PWR, SHELLY OUTPUTS", 3, "middle"))
svg.append(t(OX + W / 2, OY + H / 2, "Board outline %g x %g mm" % (W, H), 3, "middle"))
# overall dimensions
svg.append('<line x1="%.2f" y1="%.2f" x2="%.2f" y2="%.2f" stroke="black" stroke-width="0.2"/>' % (OX, OY + H + 6, OX + W, OY + H + 6))
svg.append(t(OX + W / 2, OY + H + 11, "%g mm" % W, 3, "middle"))
svg.append('<line x1="%.2f" y1="%.2f" x2="%.2f" y2="%.2f" stroke="black" stroke-width="0.2"/>' % (OX - 6, OY, OX - 6, OY + H))
svg.append('<text x="%.2f" y="%.2f" font-size="3" text-anchor="middle" transform="rotate(-90 %.2f %.2f)">%g mm</text>' % (
  OX - 8, OY + H / 2, OX - 8, OY + H / 2, H))
# holes: a cross to punch, the drill circle, and the position from the top-left corner
rows = []
for ref, x, y in holes:
  cx, cy = OX + x, OY + y
  svg.append('<circle cx="%.2f" cy="%.2f" r="%.2f" fill="none" stroke="black" stroke-width="0.25"/>' % (cx, cy, DRILL / 2))
  svg.append('<line x1="%.2f" y1="%.2f" x2="%.2f" y2="%.2f" stroke="black" stroke-width="0.15"/>' % (cx - 4, cy, cx + 4, cy))
  svg.append('<line x1="%.2f" y1="%.2f" x2="%.2f" y2="%.2f" stroke="black" stroke-width="0.15"/>' % (cx, cy - 4, cx, cy + 4))
  right = x < W / 2
  svg.append(t(cx + (5 if right else -5), cy + 1.1, ref, 3, "start" if right else "end", "bold"))
  svg.append(t(cx + (5 if right else -5), cy + (5.6 if y < H / 2 else -3.4), "%g, %g" % (x, y), 2.6, "start" if right else "end"))
  rows.append("%s %g mm from left, %g mm from top" % (ref, x, y))
ty = OY + H + 20
svg.append(t(OX, ty, "Hole centres, measured from the board's top-left corner:", 3.2, "start", "bold"))
for i, r in enumerate(rows):
  svg.append(t(OX + 4 + (i % 2) * 90, ty + 6 + (i // 2) * 5.5, r, 3.2))
svg.append(t(OX, ty + 20, "Hardware: 4 M3 x 10 mm female-female standoffs (Keystone 24433), 8 M3 x 6 mm pan head screws (McMaster-Carr 92000A116).", 3))

html = """<!DOCTYPE html><html><head><meta charset="utf-8"><style>
@page { size: 279.4mm 215.9mm; margin: 0 }
html, body { margin: 0; padding: 0 }
svg { display: block; font-family: Arial, sans-serif }
</style></head><body>
<svg xmlns="http://www.w3.org/2000/svg" width="%.1fmm" height="%.1fmm" viewBox="0 0 %.1f %.1f">%s</svg>
</body></html>""" % (PW, PH, PW, PH, "\n".join(svg))

tmp = tempfile.mkdtemp()
page = os.path.join(tmp, "template.html")
open(page, "w", encoding="utf-8").write(html)
# A profile of its own, so Edge does not hand the job to a window the owner has open.
subprocess.run([EDGE, "--headless=new", "--disable-gpu", "--no-pdf-header-footer", "--no-first-run",
                "--user-data-dir=" + os.path.join(tmp, "profile"),
                "--print-to-pdf=" + PDF, "file:///" + page.replace("\\", "/")], check=True)
if os.path.exists(PNG):
  os.remove(PNG)
# A picture of the same page for the parts-and-notes document (2026-12-28). It is not to scale: drill from the PDF.
subprocess.run([EDGE, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--no-first-run",
                "--user-data-dir=" + os.path.join(tmp, "profile2"), "--force-device-scale-factor=2",
                "--window-size=1056,816", "--screenshot=" + PNG, "file:///" + page.replace("\\", "/")], check=True)
# Edge can return before the picture is on disk.
for i in range(30):
  if os.path.exists(PNG) and os.path.getsize(PNG) > 0:
    break
  time.sleep(0.5)
assert os.path.exists(PNG), PNG
print("wrote", PDF, PNG, holes)
