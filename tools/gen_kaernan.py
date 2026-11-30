"""
Generates src/main/resources/rides/kaernan.csv – the Schwur des Kärnan layout.

  python tools/gen_kaernan.py

* Ground plan: real track centre line from OpenStreetMap (© OpenStreetMap contributors, ODbL), 1 m = 1 block.
* Tower: vertical chain lift to 73 m (with the backward free fall), crest, turn, 90° drop of 67 m (all inside the tower).
* Heights of the outdoor part are estimated from the element order (octopus arm, over-banked curve, hill, heartline roll)
  and the OSM layer tags (bridges over other track); exact heights are not published.
* Banking follows the physics: tan(bank) = v² · curvature / g, with v from the energy left after the drop.

CSV columns: x,y,z,upx,upy,upz,flags,signs   (flags: s = station, i = indoor, t = tower;
signs: several signs separated by '§§', the 4 lines of a sign by '|')
"""
import json
import math
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
G = 9.81
LIFT_TOP = 73.0 - 1.2     # lift height above the station track
DROP_BOTTOM = 4.8         # 67 m drop -> bottom ~6 m above ground
STEP = 2.0

data = json.load(open(os.path.join(ROOT, "tools", "data", "kaernan_osm_path.json"), encoding="utf-8"))
P = [tuple(p) for p in data["points"]]
TOWER_AT = data["tower_at_m"]
INDOOR_END = data["outdoor_end_m"]


# ---------------------------------------------------------------- helpers

def cum_lengths(pts):
    c = [0.0]
    for i in range(1, len(pts)):
        c.append(c[-1] + math.dist(pts[i - 1], pts[i]))
    return c


def catmull(pts, spacing):
    """Centripetal Catmull-Rom through pts, resampled by arc length."""
    if len(pts) < 2:
        return pts
    ext = [(2 * pts[0][0] - pts[1][0], 2 * pts[0][1] - pts[1][1])] + pts + [(2 * pts[-1][0] - pts[-2][0], 2 * pts[-1][1] - pts[-2][1])]
    dense = []
    for i in range(1, len(ext) - 2):
        p0, p1, p2, p3 = ext[i - 1], ext[i], ext[i + 1], ext[i + 2]
        n = max(4, int(math.dist(p1, p2) * 4))
        for k in range(n):
            t = k / n
            t2, t3 = t * t, t * t * t
            x = 0.5 * ((2 * p1[0]) + (-p0[0] + p2[0]) * t + (2 * p0[0] - 5 * p1[0] + 4 * p2[0] - p3[0]) * t2 + (-p0[0] + 3 * p1[0] - 3 * p2[0] + p3[0]) * t3)
            z = 0.5 * ((2 * p1[1]) + (-p0[1] + p2[1]) * t + (2 * p0[1] - 5 * p1[1] + 4 * p2[1] - p3[1]) * t2 + (-p0[1] + 3 * p1[1] - 3 * p2[1] + p3[1]) * t3)
            dense.append((x, z))
    dense.append(pts[-1])
    c = cum_lengths(dense)
    out, target, j = [], 0.0, 0
    while target <= c[-1]:
        while j < len(c) - 2 and c[j + 1] < target:
            j += 1
        seg = c[j + 1] - c[j]
        f = 0 if seg == 0 else (target - c[j]) / seg
        out.append((dense[j][0] + (dense[j + 1][0] - dense[j][0]) * f, dense[j][1] + (dense[j + 1][1] - dense[j][1]) * f))
        target += spacing
    if math.dist(out[-1], pts[-1]) > 0.3:
        out.append(pts[-1])
    return out


def split_at(pts, cum, s):
    for i in range(1, len(pts)):
        if cum[i] >= s:
            f = (s - cum[i - 1]) / (cum[i] - cum[i - 1])
            q = (pts[i - 1][0] + (pts[i][0] - pts[i - 1][0]) * f, pts[i - 1][1] + (pts[i][1] - pts[i - 1][1]) * f)
            return pts[:i] + [q], [q] + pts[i:]
    return pts, [pts[-1]]


def smooth_profile(keys, s):
    """Cosine-eased interpolation between (s, h) keyframes."""
    if s <= keys[0][0]:
        return keys[0][1]
    for (s0, h0), (s1, h1) in zip(keys, keys[1:]):
        if s0 <= s <= s1:
            t = (s - s0) / (s1 - s0)
            t = (1 - math.cos(math.pi * t)) / 2
            return h0 + (h1 - h0) * t
    return keys[-1][1]


def norm(v):
    l = math.sqrt(sum(c * c for c in v))
    return tuple(c / l for c in v) if l > 1e-9 else v


def cross(a, b):
    return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])


def rot_axis(v, axis, ang):
    a = norm(axis)
    c, s = math.cos(ang), math.sin(ang)
    d = sum(v[i] * a[i] for i in range(3))
    cr = cross(a, v)
    return tuple(v[i] * c + cr[i] * s + a[i] * d * (1 - c) for i in range(3))


# ---------------------------------------------------------------- ground plan

cum = cum_lengths(P)
pre_raw, post_raw = split_at(P, cum, TOWER_AT)
pre = catmull(pre_raw, 1.0)
post = catmull(post_raw, 1.0)

# heights (relative to the station track) along the original 2D distance
PRE_KEYS = [(0, 0.0), (20, 0.0), (60, -1.5), (100, 0.0), (TOWER_AT, 0.0)]
POST_KEYS = [
    (TOWER_AT, DROP_BOTTOM), (155.9, 4.0),          # pull-out after the drop, low run along the tower
    (189.0, 16.0), (206.3, 34.0),                   # first lobe of the heart figure (OSM layer 2)
    (264.0, 12.0), (321.6, 18.0), (334.6, 31.0),     # second lobe of the heart figure (layer 2)
    (370.0, 9.0), (420.0, 27.0), (470.0, 8.0),      # octopus arm swing and the high over-banked curve
    (520.0, 18.0), (570.0, 6.0), (620.0, 14.0), (672.0, 9.0),
    (720.0, 6.0), (770.0, 24.0), (820.0, 7.0),      # airtime hill on the way back
    (870.0, 9.0), (919.3, 8.0),                      # heartline roll section
    (964.7, 2.0), (984.1, 0.0),                      # into the hall and the station
]
OVERBANK = (405.0, 440.0)       # over-banked curve (> 90°)
HEART = [(193.0, 222.0, 95.0), (322.0, 348.0, 92.0)]   # steep banking of the heart lobes
HEARTLINE = (842.0, 878.0)      # heartline roll

pre_cum = cum_lengths(pre)
post_cum = [TOWER_AT + c for c in cum_lengths(post)]


def tangent(pts, i):
    a = pts[max(0, i - 1)]
    b = pts[min(len(pts) - 1, i + 1)]
    return norm((b[0] - a[0], 0.0, b[1] - a[1]))


# ---------------------------------------------------------------- pre-lift part (station + dark section)

nodes = []  # (x, y, z, up, flags, signs)


def add(x, y, z, up, flags="", signs=None):
    nodes.append([x, y, z, up, flags, signs or []])


PRE_SIGNS = [
    [8.0, ["[+train]", "coaster auto 0.3", "-", "25s"]],
    [8.0, ["[+train]", "title", "&2&lDer Schwur des Kärnan", "&aHansa-Park"]],
    [28.0, ["[+train]", "title", "&8Der Turm erwacht ...", ""]],
    [94.0, ["[+train]", "blocksection", "", "0.3"]],
    [100.0, ["[+train]", "lift", "0.32"]],
]
POST_SIGNS = [
    [INDOOR_END, ["[+train]", "brakeandslow", "18,0.25", ""]],
    [945.0, ["[+train]", "blocksection", "", "0.25"]],
    [978.0, ["[+train]", "unload", "8", "0.2"]],
]


def take_signs(lst, s):
    """Signs whose target distance has been reached (each sign goes to the first node at or after its target)."""
    out = [sg for t, sg in lst if t <= s]
    lst[:] = [[t, sg] for t, sg in lst if t > s]
    return out


last_s = -STEP
for i, (x, z) in enumerate(pre):
    s = pre_cum[i]
    if s - last_s < STEP and i != len(pre) - 1:
        continue
    last_s = s
    flags = "i"
    signs = take_signs(PRE_SIGNS, s)
    if not any("s" in n[4] for n in nodes) and s >= 8.0:
        flags += "s"
    add(x, smooth_profile(PRE_KEYS, s), z, (0.0, 1.0, 0.0), flags, signs)

# ---------------------------------------------------------------- the tower (turtle)

pos = [nodes[-1][0], nodes[-1][1], nodes[-1][2]]
f = tangent(pre, len(pre) - 1)
u = (0.0, 1.0, 0.0)
d_out = tangent(post, 0)


def seg(length, yaw=0.0, pitch=0.0, flags="t", sign_at=None):
    """Advance like the plugin's TrackBuilder (yaw > 0 = right turn, pitch > 0 = nose up)."""
    global f, u, pos
    n = max(1, int(math.ceil(length / STEP)))
    ds = length / n
    for k in range(n):
        for _ in range(2):
            if yaw:
                f = rot_axis(f, (0, 1, 0), -math.radians(yaw) / n / 2)
                u = rot_axis(u, (0, 1, 0), -math.radians(yaw) / n / 2)
            if pitch:
                r = norm(cross(f, u))
                f = rot_axis(f, r, math.radians(pitch) / n / 2)
                u = rot_axis(u, r, math.radians(pitch) / n / 2)
            if _ == 0:
                pos = [pos[i] + f[i] * ds for i in range(3)]
        signs = sign_at(k, n) if sign_at else None
        add(pos[0], pos[1], pos[2], u, flags, signs)


R1, R2, R3 = 5.0, 4.0, 6.0
seg(2)
seg(math.pi / 2 * R1, pitch=90)
vertical = LIFT_TOP - pos[1] - R2
seg(vertical * 0.6)
seg(vertical * 0.4, sign_at=lambda k, n: [["[+train]", "rollback", "12", "2"], ["[+train]", "title", "&c&lKÄRNAN!", "&7rückwärts in die Tiefe"]] if k == 0 else None)
seg(math.pi / 2 * R2, pitch=-90)
# 180° turn at the top of the tower (lift on one side, drop on the other side)
seg(2)
seg(math.pi * 3.5, yaw=180)
# the lift lets go only when the whole train is over the top
seg(2, sign_at=lambda k, n: [["[+train]", "lift", "end"]] if k == n - 1 else None)
seg(math.pi / 2 * R3 * 0.8, pitch=-90)
drop = pos[1] - DROP_BOTTOM - R3
seg(max(4.0, drop))
seg(math.pi / 2 * R3, pitch=90, sign_at=lambda k, n: [["[+train]", "photo", "&2&lDer Schwur des Kärnan"]] if k == n - 1 else None)
# low turn at the foot of the tower towards the outdoor part
fin = math.atan2(f[0], f[2])
fout = math.atan2(d_out[0], d_out[2])
turn = math.degrees(fout - fin)
while turn > 180: turn -= 360
while turn < -180: turn += 360
seg(3)
if abs(turn) > 3:
    seg(abs(math.radians(turn)) * 9.0, yaw=-turn)  # yaw sign: + = right turn
tower_end = (pos[0], pos[2])

# ---------------------------------------------------------------- outdoor part + hall at the end

offset = (tower_end[0] - post[0][0], tower_end[1] - post[0][1])
total = post_cum[-1] - post_cum[0]
outer = []
last_s = -STEP
for i, (x, z) in enumerate(post):
    s = post_cum[i]
    if i == 0 or (s - last_s < STEP and i != len(post) - 1):
        continue
    last_s = s
    w = 1.0 - (s - post_cum[0]) / total          # distribute the tower offset back to zero at the station
    outer.append((s, x + offset[0] * w, smooth_profile(POST_KEYS, s), z + offset[1] * w))
outer = outer[:-1]  # the last point is the station start again

# curvature and banking
H = [o[2] for o in outer]


def speed2(i):
    s = outer[i][0]
    lost = 0.045 * (s - TOWER_AT)
    return 2 * G * max(1.0, LIFT_TOP - H[i] - lost)


def horiz_turn(i):
    a = outer[max(0, i - 3)]
    b = outer[i]
    c = outer[min(len(outer) - 1, i + 3)]
    v1 = norm((b[1] - a[1], 0, b[3] - a[3]))
    v2 = norm((c[1] - b[1], 0, c[3] - b[3]))
    ds = math.dist((a[1], a[3]), (c[1], c[3])) or 1
    cr = v1[0] * v2[2] - v1[2] * v2[0]   # >0: turning towards +x/+z rotation
    ang = math.atan2(cr, v1[0] * v2[0] + v1[2] * v2[2])
    return ang / ds   # signed curvature (1/m)


banks = []
for i in range(len(outer)):
    k = horiz_turn(i)
    b = math.degrees(math.atan(speed2(i) * abs(k) / G))
    b = min(b, 80.0)
    s = outer[i][0]
    if OVERBANK[0] <= s <= OVERBANK[1]:
        t = (s - OVERBANK[0]) / (OVERBANK[1] - OVERBANK[0])
        b = max(b, 110.0 * math.sin(math.pi * t) ** 0.6)
    for h0, h1, hb in HEART:
        if h0 <= s <= h1:
            t = (s - h0) / (h1 - h0)
            b = max(b, hb * math.sin(math.pi * t) ** 0.6)
    banks.append(math.copysign(b, k))
# smooth banking
sm = []
for i in range(len(banks)):
    w = banks[max(0, i - 3): i + 4]
    sm.append(sum(w) / len(w))

for i, (s, x, y, z) in enumerate(outer):
    a = outer[max(0, i - 1)]
    c = outer[min(len(outer) - 1, i + 1)]
    fwd = norm((c[1] - a[1], c[2] - a[2], c[3] - a[3]))
    upv = norm(cross(cross(fwd, (0, 1, 0)), fwd)) if abs(fwd[1]) < 0.99 else (1, 0, 0)
    inward_sign = 1 if sm[i] >= 0 else -1
    # inward horizontal direction (towards the centre of the curve)
    side = norm(cross(fwd, upv))                       # right-hand side
    b = math.radians(abs(sm[i]))
    # turning sign: k > 0 means the curve bends to the right-hand side in this frame
    up = tuple(upv[j] * math.cos(b) + side[j] * math.sin(b) * inward_sign for j in range(3))
    px, py, pz = x, y, z
    flags = "i" if s >= INDOOR_END else ""
    signs = take_signs(POST_SIGNS, s)
    if HEARTLINE[0] <= s <= HEARTLINE[1]:
        t = (s - HEARTLINE[0]) / (HEARTLINE[1] - HEARTLINE[0])
        t = t * t * (3 - 2 * t)
        up = rot_axis(upv, fwd, 2 * math.pi * t)
        h = 1.1
        px, py, pz = (x + upv[0] * h - up[0] * h, y + upv[1] * h - up[1] * h, z + upv[2] * h - up[2] * h)
    add(px, py, pz, up, flags, signs)

# ---------------------------------------------------------------- write

out = os.path.join(ROOT, "src", "main", "resources", "rides", "kaernan.csv")
with open(out, "w", encoding="utf-8") as fh:
    fh.write("# Schwur des Kärnan – generated by tools/gen_kaernan.py; ground plan © OpenStreetMap contributors (ODbL)\n")
    for x, y, z, up, flags, signs in nodes:
        fh.write(f"{x:.3f},{y:.3f},{z:.3f},{up[0]:.4f},{up[1]:.4f},{up[2]:.4f},{flags},{'§§'.join('|'.join(s) for s in signs)}\n")

length = sum(math.dist(nodes[i][:3], nodes[i + 1][:3]) for i in range(len(nodes) - 1)) + math.dist(nodes[-1][:3], nodes[0][:3])
print(f"{len(nodes)} Nodes, Länge {length:.0f} m, höchster Punkt {max(n[1] for n in nodes):.1f} m, Turm-Versatz {offset[0]:.1f}/{offset[1]:.1f} m")
