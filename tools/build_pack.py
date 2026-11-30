"""
Builds the ThemeparkCoasters resource pack from the Blockbench project(s) in ../models.

  python tools/build_pack.py

Output: resourcepack/ (folder) and ThemeparkCoasters-pack.zip in the repository root, plus the SHA-1 for
server.properties.

Blockbench "Generic Model" -> Java item model:
  * the model is scaled by 0.5 (the plugin renders it with scale 2.0) so it fits the -16..32 element limit
  * element rotations above 45 degrees are split into an exact 90 degree turn of the box (corners + faces)
    and a remaining angle; remaining angles are snapped to the allowed steps (-45, -22.5, 0, 22.5, 45)
"""
import base64
import hashlib
import json
import math
import os
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
NS = "themeparkcoasters"
PACK_FORMAT = 97          # resource pack format of Minecraft 26.3
SCALE = 0.5

FACE_NORMALS = {
    "north": (0, 0, -1), "south": (0, 0, 1), "east": (1, 0, 0),
    "west": (-1, 0, 0), "up": (0, 1, 0), "down": (0, -1, 0),
}
NORMAL_FACES = {v: k for k, v in FACE_NORMALS.items()}


def rot90(v, axis, k):
    """Right-handed rotation of an integer-ish vector by k*90 degrees around axis."""
    x, y, z = v
    for _ in range(k % 4):
        if axis == "x":
            y, z = -z, y
        elif axis == "y":
            x, z = z, -x
        else:
            x, y = -y, x
    return (x, y, z)


def snap(angle):
    steps = [-45, -22.5, 0, 22.5, 45]
    return min(steps, key=lambda s: abs(s - angle))


class Converter:
    def __init__(self, bb):
        self.bb = bb
        self.res_w = bb["resolution"]["width"]
        self.res_h = bb["resolution"]["height"]
        self.groups = {g["uuid"]: g for g in bb.get("groups", [])}
        self.elements = {e["uuid"]: e for e in bb["elements"]}
        self.snapped = 0
        self.converted = 0

    def group_by_name(self, name):
        def walk(nodes):
            for n in nodes:
                if isinstance(n, dict):
                    g = self.groups.get(n["uuid"], n)
                    if g.get("name") == name:
                        return n
                    r = walk(n.get("children", []))
                    if r:
                        return r
            return None
        return walk(self.bb["outliner"])

    def collect(self, node, exclude_prefix=None):
        """All element uuids below an outliner node (optionally skipping groups whose name starts with a prefix)."""
        out = []
        for c in node.get("children", []):
            if isinstance(c, str):
                out.append(c)
            else:
                g = self.groups.get(c["uuid"], c)
                if exclude_prefix and g.get("name", "").startswith(exclude_prefix):
                    continue
                out.extend(self.collect(c, exclude_prefix))
        return out

    def convert(self, uuids, origin, model_origin):
        """origin: Blockbench point that becomes model_origin (in model pixels)."""
        def tr(p):
            return [round((p[i] - origin[i]) * SCALE + model_origin[i], 4) for i in range(3)]

        elements = []
        for u in uuids:
            e = self.elements.get(u)
            if e is None or e.get("type", "cube") != "cube" or e.get("visibility") is False:
                continue
            frm, to = list(e["from"]), list(e["to"])
            inflate = e.get("inflate", 0) or 0
            frm = [frm[i] - inflate for i in range(3)]
            to = [to[i] + inflate for i in range(3)]
            rot = e.get("rotation", [0, 0, 0]) or [0, 0, 0]
            org = e.get("origin", [0, 0, 0])
            axis, angle = None, 0.0
            for i, a in enumerate("xyz"):
                if abs(rot[i]) > 1e-6:
                    axis, angle = a, float(rot[i])
            faces = {}
            for fname, f in e.get("faces", {}).items():
                if f.get("texture") is None or "uv" not in f:
                    continue
                uv = f["uv"]
                face = {"uv": [round(uv[0] * 16 / self.res_w, 4), round(uv[1] * 16 / self.res_h, 4),
                               round(uv[2] * 16 / self.res_w, 4), round(uv[3] * 16 / self.res_h, 4)],
                        "texture": "#0"}
                if f.get("rotation"):
                    face["rotation"] = int(f["rotation"]) % 360
                faces[fname] = face
            if axis is not None:
                k = int(round(angle / 90.0))
                rest = angle - 90 * k
                if k % 4 != 0:
                    # rotate the box corners around the element origin
                    corners = []
                    for cx in (frm[0], to[0]):
                        for cy in (frm[1], to[1]):
                            for cz in (frm[2], to[2]):
                                rel = (cx - org[0], cy - org[1], cz - org[2])
                                rr = rot90(rel, axis, k)
                                corners.append((rr[0] + org[0], rr[1] + org[1], rr[2] + org[2]))
                    frm = [min(c[i] for c in corners) for i in range(3)]
                    to = [max(c[i] for c in corners) for i in range(3)]
                    new_faces = {}
                    for fname, face in faces.items():
                        n = rot90(FACE_NORMALS[fname], axis, k)
                        nn = NORMAL_FACES[tuple(int(round(c)) for c in n)]
                        if FACE_NORMALS[fname]["xyz".index(axis)] != 0:
                            face["rotation"] = (face.get("rotation", 0) + 90 * (k % 4)) % 360
                            if face["rotation"] == 0:
                                face.pop("rotation")
                        new_faces[nn] = face
                    faces = new_faces
                    self.converted += 1
                s = snap(rest)
                if abs(s - rest) > 1e-6:
                    self.snapped += 1
                angle = s
            el = {"name": e.get("name", ""), "from": tr(frm), "to": tr(to), "faces": faces}
            if axis is not None and abs(angle) > 1e-6:
                el["rotation"] = {"angle": angle, "axis": axis, "origin": tr(org)}
            for i in range(3):
                if el["from"][i] < -16 or el["to"][i] > 32:
                    print("  WARNUNG: Element ausserhalb -16..32:", el["name"], el["from"], el["to"])
            elements.append(el)
        return elements


def texture_png(bb):
    t = bb["textures"][0]
    return base64.b64decode(t["source"].split(",", 1)[1])


def write(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    mode = "wb" if isinstance(data, bytes) else "w"
    with open(path, mode, **({} if mode == "wb" else {"encoding": "utf-8"})) as f:
        f.write(data)


def model_json(elements, texture):
    return json.dumps({
        "credit": "ThemeparkCoasters - converted from Blockbench",
        "textures": {"0": f"{NS}:item/{texture}", "particle": f"{NS}:item/{texture}"},
        "elements": elements,
        "display": {
            "gui": {"rotation": [30, 135, 0], "translation": [0, -2, 0], "scale": [0.3, 0.3, 0.3]},
            "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.2, 0.2, 0.2]},
            "fixed": {"rotation": [0, 90, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]},
        },
    }, separators=(",", ":"))


def item_def(name):
    return json.dumps({"model": {"type": "minecraft:model", "model": f"{NS}:item/{name}"}}, indent=2)


def main():
    out = os.path.join(ROOT, "resourcepack")
    bb = json.load(open(os.path.join(ROOT, "models", "kaernan_zug.bbmodel"), encoding="utf-8"))
    conv = Converter(bb)

    # --- Kärnan car (car 1 without lap bars). Car origin = between the bogies at wheel bottom.
    car = conv.group_by_name("wagen_1")
    if car is None:
        sys.exit("Gruppe wagen_1 nicht gefunden")
    car_origin = car.get("origin") or conv.groups[car["uuid"]]["origin"]   # [0, 0, z0+18]
    car_origin = [0.0, 0.0, car_origin[2] + 1.0]                          # bogie middle = z0 + 19
    car_elems = conv.convert(conv.collect(car, exclude_prefix="buegel_"), car_origin, [8, 0, 8])
    # --- lap bar of seat 1, hinge at the bottom of the tubes
    lap = conv.group_by_name("buegel_1_1")
    hinge = lap.get("origin") or conv.groups[lap["uuid"]]["origin"]
    lap_elems = conv.convert(conv.collect(lap), hinge, [8, 8, 8])

    write(os.path.join(out, "assets", NS, "models", "item", "kaernan_car.json"), model_json(car_elems, "kaernan_zug"))
    write(os.path.join(out, "assets", NS, "models", "item", "kaernan_lapbar.json"), model_json(lap_elems, "kaernan_zug"))
    write(os.path.join(out, "assets", NS, "items", "kaernan_car.json"), item_def("kaernan_car"))
    write(os.path.join(out, "assets", NS, "items", "kaernan_lapbar.json"), item_def("kaernan_lapbar"))
    write(os.path.join(out, "assets", NS, "textures", "item", "kaernan_zug.png"), texture_png(bb))
    write(os.path.join(out, "pack.mcmeta"), json.dumps({"pack": {
        "description": "ThemeparkCoasters – Achterbahn-Modelle (Schwur des Kärnan)",
        "min_format": PACK_FORMAT, "max_format": PACK_FORMAT}}, indent=2, ensure_ascii=False))
    icon = os.path.join(ROOT, "models", "pack.png")
    if os.path.exists(icon):
        write(os.path.join(out, "pack.png"), open(icon, "rb").read())

    zpath = os.path.join(ROOT, "ThemeparkCoasters-pack.zip")
    with zipfile.ZipFile(zpath, "w", zipfile.ZIP_DEFLATED) as z:
        for base, _, files in os.walk(out):
            for fn in sorted(files):
                full = os.path.join(base, fn)
                arc = os.path.relpath(full, out).replace(os.sep, "/")
                zi = zipfile.ZipInfo(arc, date_time=(2026, 1, 1, 0, 0, 0))
                zi.compress_type = zipfile.ZIP_DEFLATED
                z.writestr(zi, open(full, "rb").read())
    sha1 = hashlib.sha1(open(zpath, "rb").read()).hexdigest()
    print(f"Wagen: {len(car_elems)} Elemente, Buegel: {len(lap_elems)} Elemente")
    print(f"90-Grad-Umrechnungen: {conv.converted}, gerundete Restwinkel: {conv.snapped}")
    print(f"Pack: {zpath} ({os.path.getsize(zpath)} Bytes)")
    print(f"SHA1: {sha1}")


if __name__ == "__main__":
    main()
