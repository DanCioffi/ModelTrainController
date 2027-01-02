# Builds the KiCad project for the Shelly Pro RGBWW PM track board: the schematic, the board,
# and the project file. Run it with KiCad's own Python, which has pcbnew:
#   "%LOCALAPPDATA%\Programs\KiCad\10.0\bin\python.exe" make_board.py
# Written 2026-12-28. The board is generated rather than drawn, so a change of layout is a
# change here and a fresh run, and the schematic and board are always made from one netlist.

import os, re, uuid
import pcbnew

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.dirname(HERE)
NAME = "Shelly-Track-Board"
KICAD = os.path.join(os.environ["LOCALAPPDATA"], "Programs", "KiCad", "10.0", "share", "kicad")
SYMS = os.path.join(KICAD, "symbols")
FPS = os.path.join(KICAD, "footprints")

def uid():
  return str(uuid.uuid4())

# ---------------------------------------------------------------- parts and nets

FP_TB2 = ("TerminalBlock_Phoenix", "TerminalBlock_Phoenix_MKDS-1,5-2-5.08_1x02_P5.08mm_Horizontal")
FP_TB5 = ("TerminalBlock_Phoenix", "TerminalBlock_Phoenix_MKDS-1,5-5-5.08_1x05_P5.08mm_Horizontal")
FP_FUSE = ("Fuse", "FuseHolder_Blade_ATO_Littelfuse_FLR_178.6165")
FP_D = ("Diode_THT", "D_DO-201AD_P15.24mm_Horizontal")
FP_LED = ("LED_THT", "LED_D5.0mm")
FP_R = ("Resistor_THT", "R_Axial_DIN0207_L6.3mm_D2.5mm_P10.16mm_Horizontal")
FP_HOLE = ("MountingHole", "MountingHole_3.2mm_M3")

# Each part: ref, symbol, value, footprint, manufacturer, part number, {pin: net}
parts = [
  ("J1", "Connector:Screw_Terminal_01x02", "PSU IN", FP_TB2, "Phoenix Contact", "1715721", {"1": "VIN+", "2": "GND"}),
  ("J2", "Connector:Screw_Terminal_01x02", "SHELLY PWR", FP_TB2, "Phoenix Contact", "1715721", {"1": "GND", "2": "V+"}),
  ("J3", "Connector:Screw_Terminal_01x05", "SHELLY O1-O5", FP_TB5, "Phoenix Contact", "1715750",
   {"1": "O1", "2": "O2", "3": "O3", "4": "O4", "5": "O5"}),
  ("F6", "Device:Fuse", "10A ATO", FP_FUSE, "Littelfuse", "178.6165.0002 + 0287010.PXCN", {"1": "VIN+", "2": "V+"}),
]
for n in range(1, 6):
  parts += [
    ("J%d" % (n + 3), "Connector:Screw_Terminal_01x02", "TRACK %d" % n, FP_TB2, "Phoenix Contact", "1715721",
     {"1": "V+", "2": "CTR%d" % n}),
    ("F%d" % n, "Device:Fuse", "3A ATO", FP_FUSE, "Littelfuse", "178.6165.0002 + 0287003.PXCN",
     {"1": "O%d" % n, "2": "CTR%d" % n}),
    ("D%d" % n, "Device:D_Schottky", "SB540", FP_D, "Vishay", "SB540-E3/54", {"1": "V+", "2": "CTR%d" % n}),
    ("R%d" % n, "Device:R", "3.3k", FP_R, "Yageo", "CFR-25JB-52-3K3", {"1": "V+", "2": "LED%d" % n}),
    # The owner's LED kit (2026-12-28): 3.0-3.2 V green, 20 mA most. Through 3.3k from 12-24 V it runs
    # 2.7-6.4 mA. It was a Kingbright WP7113GD.
    ("LED%d" % n, "Device:LED", "GREEN", FP_LED, "Generic (LED kit)", "5mm green 3.0-3.2V 20mA", {"1": "CTR%d" % n, "2": "LED%d" % n}),
  ]
for n in range(1, 5):
  parts.append(("H%d" % n, "Mechanical:MountingHole", "M3", FP_HOLE, "", "", {}))

sym_uuid = {p[0]: uid() for p in parts}
ROOT = uid()

# ---------------------------------------------------------------- schematic

def extract_symbol(lib, name):
  text = open(os.path.join(SYMS, lib + ".kicad_sym"), encoding="utf-8").read()
  start = text.index('\n\t(symbol "%s"' % name) + 1
  depth = 0
  i = start
  in_str = False
  while True:
    c = text[i]
    if in_str:
      if c == "\\":
        i += 1
      elif c == '"':
        in_str = False
    elif c == '"':
      in_str = True
    elif c == "(":
      depth += 1
    elif c == ")":
      depth -= 1
      if depth == 0:
        break
    i += 1
  body = text[start:i + 1]
  assert "(extends" not in body, name
  return body.replace('(symbol "%s"' % name, '(symbol "%s:%s"' % (lib, name), 1)

PIN_RE = re.compile(r'\(pin\s+\w+\s+\w+\s*\(at\s+([-\d.]+)\s+([-\d.]+)\s+(\d+)\).*?\(number\s+"([^"]+)"', re.S)

lib_ids = sorted(set(p[1] for p in parts))
lib_text = {}
pins = {}
for lid in lib_ids:
  lib, name = lid.split(":")
  body = extract_symbol(lib, name)
  lib_text[lid] = body
  pins[lid] = {m.group(4): (float(m.group(1)), float(m.group(2)), int(m.group(3))) for m in PIN_RE.finditer(body)}

def q(s):
  return '"' + s.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "\\n") + '"'

def font(hide=False, justify=None):
  j = " (justify %s)" % justify if justify else ""
  h = " (hide yes)" if hide else ""
  return "(effects (font (size 1.27 1.27))%s%s)" % (j, h)

items = []

def place_symbol(ref, x, y):
  part = next(p for p in parts if p[0] == ref)
  _, lid, value, fp, mfr, mpn, nets = part
  fpname = "%s:%s" % fp
  props = [
    ("Reference", ref, x, y - 5.08, False),
    ("Value", value, x, y + 5.08, False),
    ("Footprint", fpname, x, y, True),
    ("Datasheet", "", x, y, True),
    ("Manufacturer", mfr, x, y, True),
    ("MPN", mpn, x, y, True),
  ]
  s = '(symbol (lib_id %s) (at %.2f %.2f 0) (unit 1) (exclude_from_sim no) (in_bom %s) (on_board yes) (dnp no) (uuid %s)\n' % (
    q(lid), x, y, "yes" if mpn else "no", q(sym_uuid[ref]))
  for k, v, px, py, hide in props:
    s += '  (property %s %s (at %.2f %.2f 0) %s)\n' % (q(k), q(v), px, py, font(hide))
  for num in pins[lid]:
    s += '  (pin %s (uuid %s))\n' % (q(num), q(uid()))
  s += '  (instances (project %s (path %s (reference %s) (unit 1))))\n)' % (q(NAME), q("/" + ROOT), q(ref))
  items.append(s)
  # A short wire out of each pin and a label at its end: the labels make the connections.
  for num, net in nets.items():
    px, py, ang = pins[lid][num]
    ex, ey = x + px, y - py
    dx, dy = {0: (-1, 0), 180: (1, 0), 90: (0, 1), 270: (0, -1)}[ang]
    lx, ly = ex + dx * 2.54, ey + dy * 2.54
    items.append('(wire (pts (xy %.2f %.2f) (xy %.2f %.2f)) (stroke (width 0) (type default)) (uuid %s))' % (
      ex, ey, lx, ly, q(uid())))
    langle, just = {(1, 0): (0, "left bottom"), (-1, 0): (180, "right bottom"),
                    (0, 1): (270, "right bottom"), (0, -1): (90, "left bottom")}[(dx, dy)]
    items.append('(label %s (at %.2f %.2f %d) (fields_autoplaced yes) %s (uuid %s))' % (
      q(net), lx, ly, langle, font(justify=just), q(uid())))

def text(s, x, y, size=1.27):
  items.append('(text %s (exclude_from_sim no) (at %.2f %.2f 0) (effects (font (size %.2f %.2f)) (justify left bottom)) (uuid %s))' % (
    q(s), x, y, size, size, q(uid())))

# Power: J1 in, F6, J2 out to the Shelly, J3 the Shelly's outputs.
text("SUPPLY AND SHELLY", 25.4, 38.1, 2)
place_symbol("J1", 38.1, 50.8)
place_symbol("F6", 63.5, 50.8)
place_symbol("J2", 38.1, 76.2)
place_symbol("J3", 38.1, 109.22)
place_symbol("H1", 76.2, 81.28)
place_symbol("H2", 88.9, 81.28)
place_symbol("H3", 76.2, 93.98)
place_symbol("H4", 88.9, 93.98)
text("J1: motor supply, 12-24 V DC, 10 A.\n"
     "J2: + and GND of the Shelly Pro RGBWW PM.\n"
     "J3: Shelly O1-O5. Each output switches its track's\n"
     "center rail to GND (low-side PWM). Profile: Lights x5.", 25.4, 134.62)

# One track per column.
for n in range(1, 6):
  ox = 101.6 + (n - 1) * 60.96
  text("TRACK %d" % n, ox, 38.1, 2)
  place_symbol("F%d" % n, ox + 7.62, 55.88)
  place_symbol("D%d" % n, ox + 30.48, 55.88)
  place_symbol("R%d" % n, ox + 7.62, 88.9)
  place_symbol("LED%d" % n, ox + 30.48, 88.9)
  place_symbol("J%d" % (n + 3), ox + 12.7, 116.84)
text("Each track: outer rails to V+ (J pin 1), center rail to CTRn (J pin 2).\n"
     "Fn (3 A ATO, 5 A for a heavy engine) protects the wiring and Shelly output.\n"
     "Dn: flyback for the motor's inductance when the PWM switches off.\n"
     "LEDn lights while the track has power (Rn 3.3k: about 6 mA at 24 V).", 101.6, 134.62)

sch = '(kicad_sch (version 20250114) (generator "eeschema") (generator_version "9.0")\n'
sch += '(uuid %s)\n(paper "A3")\n' % q(ROOT)
sch += '(title_block (title "Shelly Pro RGBWW PM Track Board") (date "2027-01-02") (rev "1.2") (company "Model Train Controller"))\n'
sch += "(lib_symbols\n" + "\n".join(lib_text[l] for l in lib_ids) + "\n)\n"
sch += "\n".join(items) + "\n"
sch += '(sheet_instances (path "/" (page "1")))\n(embedded_fonts no)\n)\n'
open(os.path.join(OUT, NAME + ".kicad_sch"), "w", encoding="utf-8", newline="\n").write(sch)

# ---------------------------------------------------------------- board

# 204 x 107.7 mm, to slide into the owner's DIN rail carrier, Gaurang PHCR-200 (2027-01-02; 172 x 100 before that day, and
# 200 x 108 for an hour of it). Its drawing has the grooves 108.0 mm apart wall to wall, 1.5 mm deep and 1.65 mm high,
# and the profile (200 mm) as the board's length less 4.5 mm. So the board could be 204.5 x 108 at the very most, and is a
# little less each way, as board makers cut to about 0.2 mm. Nothing but bare board may be within 2.5 mm of an edge. The parts and tracks keep the places they had on the
# smaller board, whose top left corner is still 0, 0 below, with the new room shared out around them: the board's own
# corner is at LEFT, TOP.
W, H = 204.0, 107.7
LEFT, TOP = -16.0, -3.8
OX, OY = 50.0 - LEFT, 40.0 - TOP     # where 0, 0 is on the page

def P(x, y):
  return pcbnew.VECTOR2I(pcbnew.FromMM(OX + x), pcbnew.FromMM(OY + y))

board = pcbnew.NewBoard(os.path.join(OUT, NAME + ".kicad_pcb"))
nets = {}
for p in parts:
  for net in p[6].values():
    if net not in nets:
      ni = pcbnew.NETINFO_ITEM(board, "/" + net)
      board.Add(ni)
      nets[net] = ni

fps = {}
def place(ref, x, y, rot=0):
  part = next(p for p in parts if p[0] == ref)
  lib, name = part[3]
  fp = pcbnew.FootprintLoad(os.path.join(FPS, lib + ".pretty"), name)
  fp.SetFPID(pcbnew.LIB_ID(lib, name))
  fp.SetReference(ref)
  fp.SetValue(part[2])
  fp.SetPath(pcbnew.KIID_PATH("/" + sym_uuid[ref]))
  fp.SetSheetname("/")
  fp.SetSheetfile(NAME + ".kicad_sch")
  for k, v in (("Manufacturer", part[4]), ("MPN", part[5])):
    fp.SetField(k, v)
    fp.GetField(k).SetVisible(False)
  if not part[5]:
    fp.SetExcludedFromBOM(True)
  board.Add(fp)
  fp.SetPosition(P(x, y))
  fp.SetOrientationDegrees(rot)
  for pad in fp.Pads():
    net = part[6].get(pad.GetNumber())
    if net:
      pad.SetNet(nets[net])
  fps[ref] = fp
  return fp

def pads(ref, num):
  # Board-local positions of a footprint's pads with this number, rounded to 0.01 mm.
  out = []
  for pad in fps[ref].Pads():
    if pad.GetNumber() == num:
      v = pad.GetPosition()
      out.append((round(pcbnew.ToMM(v.x) - OX, 2), round(pcbnew.ToMM(v.y) - OY, 2)))
  return sorted(out)

def track(points, net, width, layer=pcbnew.B_Cu):
  for a, b in zip(points, points[1:]):
    t = pcbnew.PCB_TRACK(board)
    t.SetStart(P(*a))
    t.SetEnd(P(*b))
    t.SetWidth(pcbnew.FromMM(width))
    t.SetLayer(layer)
    t.SetNet(nets[net])
    board.Add(t)

def silk(s, x, y, size=1.5, rot=0, layer=pcbnew.F_SilkS):
  t = pcbnew.PCB_TEXT(board)
  t.SetText(s)
  t.SetPosition(P(x, y))
  t.SetLayer(layer)
  t.SetTextSize(pcbnew.VECTOR2I(pcbnew.FromMM(size), pcbnew.FromMM(size)))
  t.SetTextThickness(pcbnew.FromMM(size * 0.15))
  t.SetTextAngleDegrees(rot)
  board.Add(t)

def tie_fuse(ref, num, net):
  # The holder's four clips for one end are joined by the clip itself; copper joins them too,
  # so the board's connectivity agrees with the part.
  ps = pads(ref, num)
  xs = sorted(set(p[0] for p in ps))
  ys = sorted(set(p[1] for p in ps))
  track([(xs[0], ys[0]), (xs[1], ys[0]), (xs[1], ys[1]), (xs[0], ys[1]), (xs[0], ys[0])], net, 2.0)

# Outline
outline = [(LEFT, TOP), (LEFT + W, TOP), (LEFT + W, TOP + H), (LEFT, TOP + H), (LEFT, TOP)]
for a, b in zip(outline, outline[1:]):
  s = pcbnew.PCB_SHAPE(board)
  s.SetShape(pcbnew.SHAPE_T_SEGMENT)
  s.SetStart(P(*a))
  s.SetEnd(P(*b))
  s.SetLayer(pcbnew.Edge_Cuts)
  s.SetWidth(pcbnew.FromMM(0.1))
  board.Add(s)

# The terminals' wire openings face +y at no turn (seen in a 3D render, 2026-12-28): the lower row
# is not turned and the upper row is turned 180, so every opening faces the nearer edge.
# Power corner: J1 (PSU +, GND) on the lower edge, F6 above J1's +. J2, the Shelly's own power,
# sits just left of J3 with the Shelly's outputs, so the Shelly's wires are all in one place (the
# owner's request, 2026-12-28; it was beside J1). J1's GND faces J2's GND, and the trains' return
# runs straight along the lower edge between them on both layers.
J2X = 83.0
place("J1", 17, 93, 0)
place("J2", J2X, 93, 0)
place("F6", 14.5, 66, 90)
assert pads("J1", "1") == [(17.0, 93.0)] and pads("J2", "1") == [(J2X, 93.0)], (pads("J1", "1"), pads("J2", "1"))
f6in = pads("F6", "1")
f6out = pads("F6", "2")
if f6in[0][1] < f6out[0][1]:       # the turn put the supply end on top: turn the other way
  fps["F6"].SetOrientationDegrees(270)
  f6in, f6out = pads("F6", "1"), pads("F6", "2")
FUSE_ROT = fps["F6"].GetOrientationDegrees()
print("F6 in", f6in, "out", f6out)
assert any(abs(p[0] - 17.0) < 0.01 for p in f6in), f6in

# Supply: J1 + up to F6 on both layers; GND J1 to J2 on both layers (all the trains' return).
# J2's + takes V+ from the top layer's plane.
for layer in (pcbnew.B_Cu, pcbnew.F_Cu):
  track([(17.0, 93), (17.0, max(p[1] for p in f6in))], "VIN+", 4.0, layer)
  track([(22.08, 93), (J2X, 93)], "GND", 4.0, layer)
tie_fuse("F6", "1", "VIN+")
tie_fuse("F6", "2", "V+")

# Tracks: one column each. The center rail runs straight down x = xc + 16.5 on the bottom layer
# from the terminal past the diode's anode to the fuse.
place("J3", 96.34, 93, 0)
jx = {}
for pad in fps["J3"].Pads():
  v = pad.GetPosition()
  jx[pad.GetNumber()] = round(pcbnew.ToMM(v.x) - OX, 2)
levels = {1: 81, 2: 74, 3: None, 4: 74, 5: 81}
for n in range(1, 6):
  xc = 36 + (n - 1) * 27
  line = xc + 16.5
  place("J%d" % (n + 3), xc + 21.58, 6.5, 180)
  place("R%d" % n, xc, 17, 0)
  place("LED%d" % n, xc + 12.5, 24, 180)
  place("D%d" % n, xc + 1.26, 33, 0)
  place("F%d" % n, xc + 14, 66, FUSE_ROT)
  ctr = "CTR%d" % n
  fin, fout = pads("F%d" % n, "1"), pads("F%d" % n, "2")
  assert pads("J%d" % (n + 3), "2") == [(line, 6.5)], pads("J%d" % (n + 3), "2")
  assert pads("D%d" % n, "2") == [(line, 33.0)], pads("D%d" % n, "2")
  assert any(abs(p[0] - line) < 0.01 for p in fout), (fout, line)
  top = min(p[1] for p in fout)
  track([(line, 6.5), (line, 33), (line, top)], ctr, 2.6)
  tie_fuse("F%d" % n, "2", ctr)
  tie_fuse("F%d" % n, "1", "O%d" % n)
  # LED: anode from R, cathode to the center rail.
  track([pads("R%d" % n, "2")[0], pads("LED%d" % n, "2")[0]], "LED%d" % n, 0.6)
  track([pads("LED%d" % n, "1")[0], (line, 24)], ctr, 0.6)
  # Shelly output: from J3 straight up, then across at its own level, then up to the fuse.
  pin = str(n)
  px = jx[pin]
  bottom = max(p[1] for p in fin)
  if levels[n] is None:
    assert abs(px - line) < 0.01
    track([(px, 93), (line, bottom)], "O%d" % n, 2.6)
  else:
    track([(px, 93), (px, levels[n]), (line, levels[n]), (line, bottom)], "O%d" % n, 2.6)
  # Labels
  silk("TRACK %d" % n, xc + 7, 6.5, 1.5)
  silk("C", line, 13.6, 1.2)
  silk("+", xc + 21.58, 13.6, 1.2)
  silk("O%d" % n, px, 84.6, 1.3)

# The mounting holes: 5 mm in from each corner, a true rectangle of 194 x 97.7 mm (2027-01-02), not needed in the carrier.
place("H1", LEFT + 5, TOP + 5)
place("H2", LEFT + W - 5, TOP + 5)
place("H3", LEFT + W - 5, TOP + H - 5)
place("H4", LEFT + 5, TOP + H - 5)

silk("PSU", 19.54, 84.6, 1.3)
silk("+", 17, 82.2, 1.5)
silk("-", 22.08, 82.2, 1.5)
silk("SHELLY PWR", J2X + 2.54, 84.6, 1.3)
silk("GND", J2X, 82.2, 1.0)
silk("+", J2X + 5.08, 82.2, 1.5)
silk("SHELLY OUTPUTS", 106.5, 81.9, 1.3)
silk("MODEL TRAIN CONTROLLER - SHELLY PRO RGBWW TRACK BOARD 1.2", 100, 43.5, 1.5)
silk("2 OZ CU  1.6 MM FR4", 100, 46.5, 1.0)
# Fuse ratings (the owner's request, 2026-12-28): beside each fuse, and in full in the free corner
# right of J3. The track limit is the Shelly's 6 A an output; the main is the owner's
# power supply, 10 A (2026-12-30; it was 15 A, for the Shelly's 16 A in all).
silk("FUSE RATINGS (ATO BLADE)", 142, 87.0, 1.2)
silk("F1-F5 TRACKS: 3A, 5A MAX", 142, 89.6, 1.2)
silk("F6 MAIN: 10A MAX", 142, 92.2, 1.2)
def right_of(ref):
  # Board-local x just right of a footprint's body, and the middle of its height, for a turned note.
  # The left is taken by the reference.
  bb = fps[ref].GetBoundingBox(False)
  return (round(pcbnew.ToMM(bb.GetRight()) - OX + 1.4, 2),
          round((pcbnew.ToMM(bb.GetTop()) + pcbnew.ToMM(bb.GetBottom())) / 2 - OY, 2))
silk("10A MAX", *right_of("F6"), 1.2, 90)
for n in range(1, 6):
  silk("3A (5A MAX)", *right_of("F%d" % n), 1.2, 90)

# The V+ plane: the whole top layer. Pads of other nets keep their clearance automatically;
# V+ pads join it solidly, as they carry the trains' current. It stops 3 mm short of every edge (2027-01-02; it was
# 0.5), so that a metal rail or box holding the board by its edges cannot reach live copper.
z = pcbnew.ZONE(board)
z.SetLayer(pcbnew.F_Cu)
z.SetNet(nets["V+"])
z.SetIsFilled(False)
ol = z.Outline()
ol.NewOutline()
for x, y in [(LEFT + 3, TOP + 3), (LEFT + W - 3, TOP + 3), (LEFT + W - 3, TOP + H - 3), (LEFT + 3, TOP + H - 3)]:
  ol.Append(pcbnew.FromMM(OX + x), pcbnew.FromMM(OY + y))
z.SetPadConnection(pcbnew.ZONE_CONNECTION_FULL)
z.SetLocalClearance(pcbnew.FromMM(0.6))
z.SetMinThickness(pcbnew.FromMM(0.3))
board.Add(z)

ds = board.GetDesignSettings()
ds.SetCopperLayerCount(2)
pcbnew.ZONE_FILLER(board).Fill(board.Zones())

pcbnew.SaveBoard(os.path.join(OUT, NAME + ".kicad_pcb"), board)
print("saved", len(fps), "footprints,", len(nets), "nets")
