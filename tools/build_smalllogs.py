"""Compile the Small Logs mod (mods/smalllogs) into mods/smalllogs/build/smalllogs.jar.

The Java code registers the blocks; this script generates everything else into the jar: block
states, block and item models, names, recipes, loot tables and tags. The models use vanilla
textures (each wood's own log textures; spruce logs and grass for the sod roof), so the blocks
follow whatever resource pack is in use.

Run tools/build_zshim.py once before this (it downloads the server libraries, the Fabric loader
and a JDK 25 that this script reuses), and tools/build_pack.py build (it downloads Fabric API).
The client jar (the grass tint is client code) is downloaded here.

  python tools/build_smalllogs.py
"""
import glob, json, math, os, random, shutil, subprocess, sys, tomllib, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE = os.path.join(ROOT, ".cache")
SRC = os.path.join(ROOT, "mods", "smalllogs")
MOD = "smalllogs"
FABRIC_MODULES = ("fabric-api-base", "fabric-content-registries-v0", "fabric-creative-tab-api-v1",
                  "fabric-rendering-v1")

sys.path.insert(0, os.path.join(ROOT, "tools"))
import build_zshim  # noqa: E402  (shared helpers: find_jdk, download, get_json)

# name, kind, log, stripped log (None: there is none), display name, mod that adds the log (None:
# vanilla). Keep in step with WOODS in SmallLogs.java.
WOODS = [
    ("oak", "small_logs", "minecraft:oak_log", "minecraft:stripped_oak_log", "Oak", None),
    ("spruce", "small_logs", "minecraft:spruce_log", "minecraft:stripped_spruce_log", "Spruce", None),
    ("birch", "small_logs", "minecraft:birch_log", "minecraft:stripped_birch_log", "Birch", None),
    ("jungle", "small_logs", "minecraft:jungle_log", "minecraft:stripped_jungle_log", "Jungle", None),
    ("acacia", "small_logs", "minecraft:acacia_log", "minecraft:stripped_acacia_log", "Acacia", None),
    ("dark_oak", "small_logs", "minecraft:dark_oak_log", "minecraft:stripped_dark_oak_log", "Dark Oak", None),
    ("mangrove", "small_logs", "minecraft:mangrove_log", "minecraft:stripped_mangrove_log", "Mangrove", None),
    ("cherry", "small_logs", "minecraft:cherry_log", "minecraft:stripped_cherry_log", "Cherry", None),
    ("pale_oak", "small_logs", "minecraft:pale_oak_log", "minecraft:stripped_pale_oak_log", "Pale Oak", None),
    ("bamboo", "small_bundles", "minecraft:bamboo_block", "minecraft:stripped_bamboo_block", "Bamboo", None),
    ("crimson", "small_stems", "minecraft:crimson_stem", "minecraft:stripped_crimson_stem", "Crimson", None),
    ("warped", "small_stems", "minecraft:warped_stem", "minecraft:stripped_warped_stem", "Warped", None),
    ("charred", "small_logs", "graveyard:charred_log", "graveyard:stripped_charred_log", "Charred", "graveyard"),
    ("scorched", "small_logs", "graveyard:scorched_log", "graveyard:stripped_scorched_log", "Scorched", "graveyard"),
    ("rotten", "small_logs", "betterarcheology:rotten_log", None, "Rotten", "betterarcheology"),
]
NOUNS = {"small_logs": "Logs", "small_stems": "Stems", "small_bundles": "Bundles"}
END_LENGTH = 4  # how far log ends reach past the block (cabin corners, sod roof gables), in pixels

# One log, 8 by 8 pixels, as five boxes (a1, a2, b1, b2): a core and two steps on each side that round
# off the corners. Same numbers as LOG_PARTS in SmallLogsBlock.java.
LOG_PARTS = [(2, 6, 0, 8), (1, 2, 1, 7), (6, 7, 1, 7), (0, 1, 2, 6), (7, 8, 2, 6)]
ORIGINS = [(0, 0), (8, 0), (0, 8), (8, 8)]


def boxes():
    """-> [(log origin a, log origin b, x1, x2, z1, z2)] for the four logs of the upright model"""
    return [(oa, ob, oa + a1, oa + a2, ob + b1, ob + b2) for oa, ob in ORIGINS for a1, a2, b1, b2 in LOG_PARTS]


def solid(x, z):
    return any(x1 < x < x2 and z1 < z < z2 for _, _, x1, x2, z1, z2 in boxes())


def exposed(points):
    """A side face is drawn if any point just outside it is open (not inside one of the logs)."""
    return any(not solid(x, z) for x, z in points)


def template_model():
    """The upright model: four logs standing along y. Block states turn it for the x and z axes."""
    eps, elements = 0.01, []
    steps = lambda lo, hi: [lo + (hi - lo) * (i + 0.5) / 16 for i in range(16)]
    for oa, ob, x1, x2, z1, z2 in boxes():
        # the end of each small log shows the whole log end texture, shrunk to 8 by 8 pixels
        u1, u2 = (x1 - oa) * 2, (x2 - oa) * 2
        faces = {
            "up": {"uv": [u1, (z1 - ob) * 2, u2, (z2 - ob) * 2], "texture": "#end", "cullface": "up"},
            "down": {"uv": [u1, (ob + 8 - z2) * 2, u2, (ob + 8 - z1) * 2], "texture": "#end", "cullface": "down"},
        }
        # the bark at full size, as on a log; the grooves between the logs are real
        sides = {
            "west": (x1 == 0, [(x1 - eps, z) for z in steps(z1, z2)], [z1, 0, z2, 16]),
            "east": (x2 == 16, [(x2 + eps, z) for z in steps(z1, z2)], [16 - z2, 0, 16 - z1, 16]),
            "north": (z1 == 0, [(x, z1 - eps) for x in steps(x1, x2)], [16 - x2, 0, 16 - x1, 16]),
            "south": (z2 == 16, [(x, z2 + eps) for x in steps(x1, x2)], [x1, 0, x2, 16]),
        }
        for direction, (on_edge, outside, uv) in sides.items():
            if on_edge:
                faces[direction] = {"uv": uv, "texture": "#side", "cullface": direction}
            elif exposed(outside):
                faces[direction] = {"uv": uv, "texture": "#side"}
        elements.append({"from": [x1, 0, z1], "to": [x2, 16, z2], "faces": faces})
    # the gap in the middle, where the four logs meet: a dark bark end, set back half a pixel
    elements.append({"from": [6, 0.5, 6], "to": [10, 15.5, 10], "faces": {
        "up": {"uv": [0, 0, 4, 4], "texture": "#side"}, "down": {"uv": [0, 0, 4, 4], "texture": "#side"}}})
    return {"parent": "minecraft:block/block", "textures": {"particle": "#side"}, "elements": elements}


# ----- cabin corners: logs lying along x or z, built directly in place -----
CROSS = {"x": ("y", "z"), "y": ("x", "z"), "z": ("x", "y")}  # the two axes across a log, (a, b)
FACES = {"down": ("y", -1), "up": ("y", 1), "north": ("z", -1), "south": ("z", 1), "west": ("x", -1), "east": ("x", 1)}
FACE_UV = {"down": ("x", "z"), "up": ("x", "z"), "north": ("x", "y"), "south": ("x", "y"), "west": ("z", "y"), "east": ("z", "y")}


def log_boxes(axis, oa, ob, start, end):
    """One log along axis from start to end, its cross-section at (oa, ob) -> boxes {"x": (lo, hi), ..., "log": ...}"""
    a, b = CROSS[axis]
    return [{axis: (start, end), a: (oa + a1, oa + a2), b: (ob + b1, ob + b2), "log": (axis, oa, ob)}
            for a1, a2, b1, b2 in LOG_PARTS]


def inside(boxes, point):
    return any(all(box[k][0] < point[k] < box[k][1] for k in "xyz") for box in boxes)


def lying_elements(own, others):
    """Model elements for the boxes in own; faces hidden inside own or others are left out."""
    eps, everything, elements = 0.01, own + others, []
    for box in own:
        axis, oa, ob = box["log"]
        a, b = CROSS[axis]
        origin = {a: oa, b: ob}
        faces = {}
        for direction, (n, sign) in FACES.items():
            plane = box[n][1] if sign > 0 else box[n][0]
            u, v = FACE_UV[direction]
            in_block = 0 <= box[n][0] and box[n][1] <= 16
            on_edge = plane in (0, 16) and in_block
            if not on_edge:
                grid = lambda k: [box[k][0] + (box[k][1] - box[k][0]) * (i + 0.5) / 8 for i in range(8)]
                points = [{n: plane + sign * eps, u: pu, v: pv} for pu in grid(u) for pv in grid(v)]
                if all(inside(everything, pt) for pt in points):
                    continue
            if n == axis:
                # a log end: the whole log end texture shrunk to the 8 by 8 pixels of the small log
                uv = [(box[u][0] - origin[u]) * 2, 0, (box[u][1] - origin[u]) * 2, 0]
                if v == "y":
                    uv[1], uv[3] = (origin[v] + 8 - box[v][1]) * 2, (origin[v] + 8 - box[v][0]) * 2
                else:
                    uv[1], uv[3] = (box[v][0] - origin[v]) * 2, (box[v][1] - origin[v]) * 2
                face = {"uv": uv, "texture": "#end"}
            else:
                # bark at full size, the grain along the log (turned when the log runs along the face's u)
                across = v if u == axis else u
                lo, hi = box[axis]
                length = (lo % 16, lo % 16 + (hi - lo))
                face = {"uv": [box[across][0], length[0], box[across][1], length[1]], "texture": "#side"}
                if u == axis:
                    face["rotation"] = 90
            if on_edge:
                face["cullface"] = direction
            faces[direction] = face
        elements.append({"from": [box["x"][0], box["y"][0], box["z"][0]],
                         "to": [box["x"][1], box["y"][1], box["z"][1]], "faces": faces})
    return elements


POINTING = [("north", "east"), ("north", "west"), ("south", "east"), ("south", "west")]


def corner_boxes(pointing=None):
    """A crossing (T or + junction, pointing None): the lower pair of logs along x, the upper pair along z.

    An L corner pointing (z side, x side): in each course the outer log runs through (and reaches out,
    see end_boxes), and the inner log of each wall turns the corner: two half-length logs meeting in
    the inner quarter, so the outer faces of both walls show unbroken logs. As in SmallLogsBlock.java.
    """
    if pointing is None:
        return (log_boxes("x", 0, 0, 0, 16) + log_boxes("x", 0, 8, 0, 16)
                + log_boxes("z", 0, 8, 0, 16) + log_boxes("z", 8, 8, 0, 16))
    z, x = pointing
    z_out = 0 if z == "north" else 8   # the outer half across the x wall (z) ...
    x_out = 8 if x == "east" else 0    # ... and across the z wall (x)
    x_in, z_in = 8 - x_out, 8 - z_out  # the inner halves
    return (log_boxes("x", 0, z_out, 0, 16)               # lower course: the outer log along x
            + log_boxes("x", 0, z_in, x_in, x_in + 8)     # the inner log of the x wall, up to the corner
            + log_boxes("z", x_out, 0, z_in, z_in + 8)    # the outer log of the z wall, up to the outer log
            + log_boxes("z", x_out, 8, 0, 16)             # upper course: the outer log along z
            + log_boxes("z", x_in, 8, z_in, z_in + 8)     # the inner log of the z wall, up to the corner
            + log_boxes("x", 8, z_out, x_in, x_in + 8))   # the outer log of the x wall, up to the outer log


# The log ends of an L corner: the outer log of each pair reaches past the block on the side the
# corner points to. (course, side it reaches out on, half of the pair) -> model name suffix
END_PIECES = [("x", x, z) for x in ("east", "west") for z in ("north", "south")] + \
             [("z", z, x) for z in ("north", "south") for x in ("east", "west")]


def end_boxes(course, side, half):
    """the outer log of a corner's lower (x) or upper (z) pair, reaching past the block on side"""
    lo, hi = (16, 16 + END_LENGTH) if side in ("east", "south") else (-END_LENGTH, 0)
    if course == "x":  # the lower pair: logs along x at y 0..8, the outer one on the north or south half
        return log_boxes("x", 0, 0 if half == "north" else 8, lo, hi)
    return log_boxes("z", 8 if half == "east" else 0, 8, lo, hi)  # the upper pair, along z at y 8..16


def template(elements):
    return {"parent": "minecraft:block/block", "textures": {"particle": "#side"}, "elements": elements}


def texture(block_id, suffix=""):
    ns, path = block_id.split(":")
    return f"{ns}:block/{path}{suffix}"


# --- Sod roof: small spruce logs under a layer of turf ---------------------------------------------
# In the models the logs lie along z, in 8 by 8 pixel cells across x and y like the small logs blocks:
# across the slope of the stairs (facing east in the models), along AXIS for the block and the slab.
SOD_DEPTH = 2  # pixels of grass
SOD_TEXTURES = {"end": "minecraft:block/spruce_log_top", "side": "minecraft:block/spruce_log",
                "grass": "minecraft:block/grass_block_top", "particle": "minecraft:block/spruce_log"}
# vanilla stair shapes, bottom half, facing east (as minecraft:block/stairs, inner_stairs, outer_stairs)
STAIR_BOXES = {"": [(0, 0, 0, 16, 8, 16), (8, 8, 0, 16, 16, 16)],
               "_inner": [(0, 0, 0, 16, 8, 16), (8, 8, 0, 16, 16, 16), (0, 8, 8, 8, 16, 16)],
               "_outer": [(0, 0, 0, 16, 8, 16), (8, 8, 8, 16, 16, 16)]}
STAIRS_DISPLAY = {  # as minecraft:block/stairs, so the item shows its step
    "gui": {"rotation": [30, 135, 0], "translation": [0, 0, 0], "scale": [0.625, 0.625, 0.625]},
    "head": {"rotation": [0, -90, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]},
    "thirdperson_lefthand": {"rotation": [75, -135, 0], "translation": [0, 2.5, 0], "scale": [0.375, 0.375, 0.375]}}
GRASS_TINT = [{"type": "minecraft:grass", "downfall": 1.0, "temperature": 0.5}]  # as the grass block item
FACING_Y = {"east": 0, "south": 90, "west": 180, "north": 270}
NEIGHBOUR = {"down": (0, -1, 0), "up": (0, 1, 0), "north": (0, 0, -1), "south": (0, 0, 1),
             "west": (-1, 0, 0), "east": (1, 0, 0)}


# Tufts of grass and fern standing on the turf, scattered at random: each shape gets TUFT_LAYOUTS
# layouts and the block states pick one by the block's position, so a roof does not repeat. A tuft is
# kept only where its whole footprint is one level surface, so on a stair it never cuts into the step.
TUFT_LAYOUTS = 4
TUFT_PLANTS = ["short_grass"] * 3 + ["fern"]
TUFT_SPACING = 3.5  # least distance between two tufts
TUFT_TEXTURES = {"short_grass": "minecraft:block/short_grass", "fern": "minecraft:block/fern",
                 "particle": "minecraft:block/spruce_log"}


def tuft_elements(boxes, seed):
    """Crossed planes of grass and fern, like small plants, on the level top surfaces of the boxes."""
    rng = random.Random(seed)
    solid = {(x, y, z) for x0, y0, z0, x1, y1, z1 in boxes
             for x in range(x0, x1) for y in range(y0, y1) for z in range(z0, z1)}
    top = {(x, z): max((y + 1 for y in range(16) if (x, y, z) in solid), default=None)
           for x in range(16) for z in range(16)}
    wanted, placed, elements = rng.randint(6, 9), [], []
    for _ in range(400):
        if len(placed) >= wanted:
            break
        width, angle, height = rng.choice((6, 7, 8)), rng.choice((45, 22.5, -22.5, 0)), rng.randint(5, 10)
        # how far the two crossed planes reach from the centre along x and z
        reach = width / 2 * max(abs(math.cos(math.radians(angle))), abs(math.sin(math.radians(angle))))
        cx, cz = (round(rng.uniform(reach, 16 - reach) * 2) / 2 for _ in range(2))
        if cx - reach < 0 or cx + reach > 16 or cz - reach < 0 or cz + reach > 16:
            continue
        if any(math.hypot(cx - px, cz - pz) < TUFT_SPACING for px, pz in placed):
            continue
        levels = {top[x, z] for x in range(math.floor(cx - reach), math.ceil(cx + reach))
                  for z in range(math.floor(cz - reach), math.ceil(cz + reach))}
        if len(levels) != 1 or None in levels:
            continue
        placed.append((cx, cz))
        y = levels.pop()
        face = {"uv": [0, 0, 16, 16], "texture": "#" + rng.choice(TUFT_PLANTS), "tintindex": 0}
        if y == 16:  # on the top face of the block: hidden under a block above, and lit from above
            face["cullface"] = "up"
        turn = {"rotation": {"origin": [cx, y, cz], "axis": "y", "angle": angle}} if angle else {}
        w = width / 2
        elements.append({"from": [cx - w, y, cz], "to": [cx + w, y + height, cz], **turn,
                         "shade": False, "faces": {"north": face, "south": face}})
        elements.append({"from": [cx, y, cz - w], "to": [cx, y + height, cz + w], **turn,
                         "shade": False, "faces": {"west": face, "east": face}})
    return elements


def flipped(boxes):
    """the same boxes upside down (a top-half stair or slab)"""
    return [(x0, 16 - y1, z0, x1, 16 - y0, z1) for x0, y0, z0, x1, y1, z1 in boxes]


def sod_parts(boxes, risers, gable=False):
    """The parts of a solid made of boxes -> (turf, logs, filler).

    turf: boxes of grass, SOD_DEPTH deep under every open top and (risers: a stair seen from above)
    along the step faces inside the block, as turf laid over the step. Worked out on 1-pixel voxels,
    merged back into as few boxes as it takes.

    logs: round small logs, as in the cabin walls, one in each 8-pixel cell the turf leaves, running
    along z (along the roof, across the slope of a stair facing east). On a gable (a stair at the end
    of its row) those with another log on them run along x instead, down the slope, so the bottom row
    continues the logs of the gable wall. Runs of cells along a log's way make one long log.

    filler: bark filling the notches between the round logs and the block's sides where a notch reaches
    two sides (say the bottom and the front): two roof rows touch only along an edge, and there such a
    notch would be a slit to the sky. Notches open to one side only stay: the grooves between logs.
    """
    solid = {(x, y, z) for x0, y0, z0, x1, y1, z1 in boxes
             for x in range(x0, x1) for y in range(y0, y1) for z in range(z0, z1)}

    def open_inside(p):  # an empty voxel within the block: the space in front of a step
        return all(0 <= c < 16 for c in p) and p not in solid

    def grassy(x, y, z):
        if any((x, y + d, z) not in solid for d in range(1, SOD_DEPTH + 1)):
            return True
        return risers and any(open_inside((x + dx * d, y, z + dz * d))
                              for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)) for d in range(1, SOD_DEPTH + 1))

    grass = {p for p in solid if grassy(*p)}
    cells = {(x // 8, y // 8, z // 8) for x, y, z in solid - grass}
    covered = {c for c in cells if gable and (c[0], c[1] + 1, c[2]) in cells}
    logs = []
    for along in ("z", "x"):
        group = sorted(c for c in cells if (c in covered) == (along == "x"))
        k = 2 if along == "z" else 0  # the cell index along the log
        runs = {}
        for c in group:
            runs.setdefault(tuple(c[i] for i in range(3) if i != k), []).append(c[k])
        for across, steps in runs.items():
            steps.sort()
            first = steps[0]
            for i, step in enumerate(steps):
                if i + 1 == len(steps) or steps[i + 1] != step + 1:
                    if along == "z":  # across = (cell x, cell y)
                        logs += log_boxes("z", across[0] * 8, across[1] * 8, first * 8, (step + 1) * 8)
                    else:  # across = (cell y, cell z)
                        logs += log_boxes("x", across[0] * 8, across[1] * 8, first * 8, (step + 1) * 8)
                    if i + 1 < len(steps):
                        first = steps[i + 1]

    notch = solid - grass - log_voxels(logs)
    filler, seen = set(), set()
    for start in sorted(notch):
        if start in seen:
            continue
        component, todo, sides = [], [start], set()
        seen.add(start)
        while todo:
            x, y, z = todo.pop()
            component.append((x, y, z))
            sides |= {side for side, at in (("west", x == 0), ("east", x == 15), ("down", y == 0), ("up", y == 15)) if at}
            for dx, dy, dz in NEIGHBOUR.values():
                q = (x + dx, y + dy, z + dz)
                if q in notch and q not in seen:
                    seen.add(q)
                    todo.append(q)
                elif open_inside(q):
                    sides.add("step")  # the open space over the lower step of a stair
        if len(sides) > 1:
            filler |= set(component)
    return merged(grass), logs, merged(filler)


def log_voxels(logs):
    return {(x, y, z) for box in logs for x in range(max(box["x"][0], 0), min(box["x"][1], 16))
            for y in range(max(box["y"][0], 0), min(box["y"][1], 16))
            for z in range(max(box["z"][0], 0), min(box["z"][1], 16))}


def as_box(x0, y0, z0, x1, y1, z1):
    return {"x": (x0, x1), "y": (y0, y1), "z": (z0, z1)}


def covered_faces_removed(elements, boxes):
    """Leave out the faces of elements that lie inside boxes. lying_elements keeps every face on the
    block's sides; one under the turf would flicker against the turf's own face in the same plane."""
    eps = 0.01
    inside_any = lambda pt: any(all(b[k][0] < pt[i] < b[k][1] for i, k in enumerate("xyz")) for b in boxes)
    for e in elements:
        for face in list(e["faces"]):
            n, sign = FACES[face]
            i = "xyz".index(n)
            plane = (e["to"] if sign > 0 else e["from"])[i] - sign * eps  # just inside the element
            others = [j for j in range(3) if j != i]
            grid = lambda j: [e["from"][j] + (e["to"][j] - e["from"][j]) * (k + 0.5) / 4 for k in range(4)]
            points = []
            for a in grid(others[0]):
                for b in grid(others[1]):
                    pt = [0, 0, 0]
                    pt[i], pt[others[0]], pt[others[1]] = plane, a, b
                    points.append(pt)
            if all(inside_any(pt) for pt in points):
                del e["faces"][face]
    return [e for e in elements if e["faces"]]


def block_elements(boxes, texture, filled, tint=False):
    """Plain box elements: faces on the block's sides cull against neighbours, hidden faces are left out."""
    elements = []
    for x0, y0, z0, x1, y1, z1 in boxes:
        faces = {}
        for face, (dx, dy, dz) in NEIGHBOUR.items():
            # the voxels just outside this face of the box
            xs = [x1] if dx > 0 else [x0 - 1] if dx < 0 else range(x0, x1)
            ys = [y1] if dy > 0 else [y0 - 1] if dy < 0 else range(y0, y1)
            zs = [z1] if dz > 0 else [z0 - 1] if dz < 0 else range(z0, z1)
            if all((x, y, z) in filled for x in xs for y in ys for z in zs):
                continue  # hidden
            f = {"texture": texture}
            if tint:
                f["tintindex"] = 0
            edge = (x1 if dx > 0 else x0 if dx < 0 else None, y1 if dy > 0 else y0 if dy < 0 else None,
                    z1 if dz > 0 else z0 if dz < 0 else None)
            if any(c in (0, 16) for c in edge if c is not None):
                f["cullface"] = face
            faces[face] = f
        if faces:
            elements.append({"from": [x0, y0, z0], "to": [x1, y1, z1], "faces": faces})
    return elements


def voxels(boxes):
    return {(x, y, z) for x0, y0, z0, x1, y1, z1 in boxes
            for x in range(x0, x1) for y in range(y0, y1) for z in range(z0, z1)}


def cut_away(boxes, cutters):
    """boxes ({"x": (lo, hi), ...} plus anything else, kept) less whatever lies inside the cutters"""
    for c in cutters:
        pieces = []
        for b in boxes:
            if any(min(b[k][1], c[k][1]) <= max(b[k][0], c[k][0]) for k in "xyz"):
                pieces.append(b)  # no overlap
                continue
            rest = dict(b)
            for k in "xyz":  # slice off what lies below and above the cutter along each axis in turn
                if rest[k][0] < c[k][0]:
                    pieces.append({**rest, k: (rest[k][0], c[k][0])})
                if c[k][1] < rest[k][1]:
                    pieces.append({**rest, k: (c[k][1], rest[k][1])})
                rest[k] = (max(rest[k][0], c[k][0]), min(rest[k][1], c[k][1]))
        boxes = pieces
    return boxes


def sod_elements(boxes, risers, gable=False):
    """Model elements for the turf, the logs and the filler of a solid made of boxes (see sod_parts)."""
    turf, logs, filler = sod_parts(boxes, risers, gable)
    filled = log_voxels(logs) | voxels(turf) | voxels(filler)
    # The logs stop where the turf begins: a log face under the turf's face in the same plane (the
    # turf's edge on the side of a block) would flicker against it.
    logs = cut_away(logs, [as_box(*b) for b in turf])
    covering = [as_box(*b) for b in turf + filler]
    return (covered_faces_removed(lying_elements(logs, covering), covering)
            + block_elements(filler, "#side", filled) + block_elements(turf, "#grass", filled, tint=True))


def sod_end_elements(boxes, risers, side):
    """The ends of the logs that run along the roof (the ones under the turf), reaching END_LENGTH past
    the north (side "left" of a stair facing east) or the south side ("right"), as on the corners of
    the cabin walls."""
    turf, logs, filler = sod_parts(boxes, risers, gable=True)
    north = side == "left"
    ends = []
    for box in logs:
        axis, oa, ob = box["log"]
        if axis == "z" and (box["z"][0] == 0 if north else box["z"][1] == 16):
            lo, hi = (-END_LENGTH, 0) if north else (16, 16 + END_LENGTH)
            ends.append({**box, "z": (lo, hi)})
    return lying_elements(ends, logs + [as_box(*b) for b in turf])


def merged(cells):
    """greedy: the voxels as boxes, each grown along x, then z, then y"""
    cells, out = set(cells), []
    for x, y, z in sorted(cells, key=lambda p: (p[1], p[2], p[0])):
        if (x, y, z) not in cells:
            continue
        x1 = x + 1
        while (x1, y, z) in cells:
            x1 += 1
        z1 = z + 1
        while all((i, y, z1) in cells for i in range(x, x1)):
            z1 += 1
        y1 = y + 1
        while all((i, y1, k) in cells for i in range(x, x1) for k in range(z, z1)):
            y1 += 1
        cells -= {(i, j, k) for i in range(x, x1) for j in range(y, y1) for k in range(z, z1)}
        out.append((x, y, z, x1, y1, z1))
    return out


def loot(block, slab=False):
    entry = {"type": "minecraft:item", "name": f"{MOD}:{block}"}
    pool = {"rolls": 1.0, "entries": [entry]}
    if slab:  # as vanilla slabs: a double slab drops two
        entry["functions"] = [
            {"conditions": [{"block": f"{MOD}:{block}", "condition": "minecraft:block_state_property",
                             "properties": {"type": "double"}}],
             "count": 2.0, "function": "minecraft:set_count"},
            {"function": "minecraft:explosion_decay"}]
    else:
        pool["conditions"] = [{"condition": "minecraft:survives_explosion"}]
    return {"type": "minecraft:block", "pools": [pool], "random_sequence": f"{MOD}:blocks/{block}"}


def sod_files(files, names, axe):
    """Each shape is two models: the turf (logs and grass) and the tufts on it (grass and fern, which
    render cut out by their textures' transparency); block states put the two together."""
    small_logs = list(axe)  # every small logs block so far: what the sod roof is made of
    blocks = f"assets/{MOD}/models/block/"

    def shape(name, boxes, risers=False, display=None, smooth=True, ends=False, gable=False):
        turf = {"parent": "minecraft:block/block", "textures": SOD_TEXTURES}
        if not smooth:
            # The block's own light is 0 inside a full opaque block, so smooth lighting would draw the
            # tufts on it dark; flat lighting lights them from the block above (their cullface).
            turf["ambientocclusion"] = False
        if display:
            turf["display"] = display
        turf["elements"] = sod_elements(boxes, risers)
        files[blocks + name + ".json"] = turf
        if gable:  # the stair at the end of its row: its bottom row of logs runs down the slope
            files[blocks + name + "_gable.json"] = {**turf, "elements": sod_elements(boxes, risers, gable=True)}
        for side in ("left", "right") if ends else ():
            files[blocks + f"{name}_end_{side}.json"] = {
                "parent": "minecraft:block/block", "textures": SOD_TEXTURES,
                "elements": sod_end_elements(boxes, risers, side)}
        for i in range(TUFT_LAYOUTS):
            tufts = {"parent": "minecraft:block/block", "textures": TUFT_TEXTURES,
                     "elements": tuft_elements(boxes, f"{name}/{i}")}
            if display:
                tufts["display"] = display
            files[blocks + f"{name}_tufts_{i}.json"] = tufts

    shape("sod_roof", [(0, 0, 0, 16, 16, 16)], smooth=False, ends=True)
    shape("sod_roof_slab", [(0, 0, 0, 16, 8, 16)], ends=True)
    shape("sod_roof_slab_top", flipped([(0, 0, 0, 16, 8, 16)]), ends=True)
    for suffix, boxes in STAIR_BOXES.items():
        shape(f"sod_roof_stairs{suffix}", boxes, True, STAIRS_DISPLAY, ends=suffix == "", gable=suffix == "")
        # Upside down only in y (vanilla turns its models x=180, which also mirrors z), so the top half
        # takes the same y rotations as the bottom half below.
        shape(f"sod_roof_stairs{suffix}_top", flipped(boxes), False, STAIRS_DISPLAY)

    def both(when, model, y=0, turf_when=None):
        """The turf, then one of the tuft layouts, picked by the block's position (the first part decides
        smooth lighting for the block). No uvlock: the bark and the log ends turn with the logs."""
        turf = {"model": f"{MOD}:block/{model}"}
        tufts = [{"model": f"{MOD}:block/{model}_tufts_{i}"} for i in range(TUFT_LAYOUTS)]
        if y:
            turf["y"] = y
            for t in tufts:
                t["y"] = y
        return [{"when": turf_when or when, "apply": turf}, {"when": when, "apply": tufts}]

    parts = []
    for facing, base in FACING_Y.items():
        for half in ("bottom", "top"):
            top = "_top" if half == "top" else ""
            for stair, suffix, turn in (("straight", "", 0), ("outer_right", "_outer", 0), ("outer_left", "_outer", 270),
                                        ("inner_right", "_inner", 0), ("inner_left", "_inner", 270)):
                when = {"facing": facing, "half": half, "shape": stair}
                y = (base + turn) % 360
                if stair == "straight" and half == "bottom":
                    # the turf model depends on whether the stair ends a row (a gable)
                    parts += both(when, "sod_roof_stairs", y, {**when, "left_end": "false", "right_end": "false"})
                    gable = {"model": f"{MOD}:block/sod_roof_stairs_gable"}
                    if y:
                        gable["y"] = y
                    parts.insert(len(parts) - 1, {"when": {"OR": [{**when, "left_end": "true"}, {**when, "right_end": "true"}]},
                                                  "apply": gable})
                else:
                    parts += both(when, f"sod_roof_stairs{suffix}{top}", y)
        # a straight stair at the end of its row: the log ends reach out (left: north in the model)
        for side in ("left", "right"):
            end = {"model": f"{MOD}:block/sod_roof_stairs_end_{side}"}
            if base:
                end["y"] = base
            parts.append({"when": {"facing": facing, "half": "bottom", "shape": "straight", f"{side}_end": "true"},
                          "apply": end})
    files[f"assets/{MOD}/blockstates/sod_roof_stairs.json"] = {"multipart": parts}
    def log_ends(when, model, axis, y):
        """The log ends past the low (north, west) and the high (south, east) side along AXIS. The
        models reach out north (left) and south (right); turned y=90 for axis x, north becomes east."""
        parts = []
        for state, side in (("low_end", "left" if axis == "z" else "right"), ("high_end", "right" if axis == "z" else "left")):
            end = {"model": f"{MOD}:block/{model}_end_{side}"}
            if y:
                end["y"] = y
            parts.append({"when": {**when, state: "true"}, "apply": end})
        return parts

    slab, full = [], []
    for axis, y in (("z", 0), ("x", 90)):  # the models have their logs along z
        for kind, model in (("bottom", "sod_roof_slab"), ("top", "sod_roof_slab_top"), ("double", "sod_roof")):
            slab += both({"type": kind, "axis": axis}, model, y) + log_ends({"type": kind, "axis": axis}, model, axis, y)
        full += both({"axis": axis}, "sod_roof", y) + log_ends({"axis": axis}, "sod_roof", axis, y)
    files[f"assets/{MOD}/blockstates/sod_roof_slab.json"] = {"multipart": slab}
    files[f"assets/{MOD}/blockstates/sod_roof.json"] = {"multipart": full}

    for block, display in (("sod_roof", "Sod Roof"), ("sod_roof_stairs", "Sod Roof Stairs"), ("sod_roof_slab", "Sod Roof Slab")):
        files[f"assets/{MOD}/items/{block}.json"] = {"model": {"type": "minecraft:composite", "models": [
            {"type": "minecraft:model", "model": f"{MOD}:block/{block}", "tints": GRASS_TINT},
            {"type": "minecraft:model", "model": f"{MOD}:block/{block}_tufts_0", "tints": GRASS_TINT}]}}
        names[f"block.{MOD}.{block}"] = display
        files[f"data/{MOD}/loot_table/blocks/{block}.json"] = loot(block, slab=block == "sod_roof_slab")
        axe.append(f"{MOD}:{block}")

    shaped = lambda key, pattern, block, count: {  # noqa: E731
        "type": "minecraft:crafting_shaped", "category": "building", "key": key, "pattern": pattern,
        "result": {"count": count, "id": f"{MOD}:{block}"}}
    sod = f"{MOD}:sod_roof"
    # turf from things you have on day one (a grass block needs Silk Touch): seeds and dirt, on small logs
    files[f"data/{MOD}/tags/item/small_logs.json"] = {"replace": False, "values": small_logs}
    files[f"data/{MOD}/recipe/sod_roof.json"] = shaped(
        {"S": "minecraft:wheat_seeds", "D": "minecraft:dirt", "L": f"#{MOD}:small_logs"}, ["S", "D", "L"], "sod_roof", 2)
    files[f"data/{MOD}/recipe/sod_roof_stairs.json"] = shaped({"#": sod}, ["#  ", "## ", "###"], "sod_roof_stairs", 4)
    files[f"data/{MOD}/recipe/sod_roof_slab.json"] = shaped({"#": sod}, ["###"], "sod_roof_slab", 6)
    for block, count in (("sod_roof_stairs", 1), ("sod_roof_slab", 2)):
        files[f"data/{MOD}/recipe/{block}_from_stonecutting.json"] = {
            "type": "minecraft:stonecutting", "ingredient": sod, "result": {"count": count, "id": f"{MOD}:{block}"}}
    for kind in ("block", "item"):
        files[f"data/minecraft/tags/{kind}/stairs.json"] = {"replace": False, "values": [f"{MOD}:sod_roof_stairs"]}
        files[f"data/minecraft/tags/{kind}/slabs.json"] = {"replace": False, "values": [f"{MOD}:sod_roof_slab"]}


# --- single small logs and small log fences ----------------------------------------------------------
SINGLE = {"small_logs": "small_log", "small_stems": "small_stem", "small_bundles": "small_bundle"}
SINGLE_NOUNS = {"small_logs": "Log", "small_stems": "Stem", "small_bundles": "Bundle"}
FENCE_GUI = {"gui": {"rotation": [30, 135, 0], "translation": [0, 0, 0], "scale": [0.625, 0.625, 0.625]},
             "fixed": {"rotation": [0, 90, 0], "translation": [0, 0, 0], "scale": [0.5, 0.5, 0.5]}}


def fence_boxes():
    """-> {model suffix: boxes}: the upright post, an arm from it to the north side (the others are
    turned), and a straight log through the block along z (a straight run has no post)"""
    post = log_boxes("y", 4, 4, 0, 16)
    arm = cut_away(log_boxes("z", 4, 4, 0, 8), post)
    return {"post": post, "side": arm, "straight": log_boxes("z", 4, 4, 0, 16)}


def single_files(files):
    """the templates of the single small log (one model per axis and quarter) and of the fence"""
    for axis in "xyz":
        for i, (oa, ob) in enumerate(ORIGINS):
            files[f"assets/{MOD}/models/block/template_small_log_{axis}_{i}.json"] = template(
                lying_elements(log_boxes(axis, oa, ob, 0, 16), []))
    files[f"assets/{MOD}/models/block/template_small_log_item.json"] = template(
        lying_elements(log_boxes("x", 4, 4, 0, 16), []))
    parts = fence_boxes()
    for name, boxes in parts.items():
        others = parts["post"] if name == "side" else []
        files[f"assets/{MOD}/models/block/template_small_log_fence_{name}.json"] = template(lying_elements(boxes, others))
    south = [{**b, "z": (16 - b["z"][1], 16 - b["z"][0])} for b in parts["side"]]
    inventory = template(lying_elements(parts["post"] + parts["side"] + south, []))
    inventory["display"] = FENCE_GUI
    files[f"assets/{MOD}/models/block/template_small_log_fence_inventory.json"] = inventory


def single_blocks(files, names, axe, wood, kind, source, stripped, display, mod, textures):
    """the single small log and the small log fence of one wood, plain or stripped"""
    prefix = "stripped_" if stripped else ""
    single, fence, full = f"{prefix}{wood}_{SINGLE[kind]}", f"{prefix}{wood}_{SINGLE[kind]}_fence", f"{prefix}{wood}_{kind}"
    noun = f"Small {'Stripped ' if stripped else ''}{display} {SINGLE_NOUNS[kind]}"
    blocks = f"assets/{MOD}/models/block/"

    def model(name, template_name):
        files[blocks + f"{name}.json"] = {"parent": f"{MOD}:block/{template_name}", "textures": textures}
        return f"{MOD}:block/{name}"

    # the single log: each quarter that holds a log shows it
    parts = []
    for axis in "xyz":
        for i in range(4):
            parts.append({"when": {"axis": axis, f"log_{i}": "true"},
                          "apply": {"model": model(f"{single}_{axis}_{i}", f"template_small_log_{axis}_{i}")}})
    files[f"assets/{MOD}/blockstates/{single}.json"] = {"multipart": parts}
    files[f"assets/{MOD}/items/{single}.json"] = {"model": {"type": "minecraft:model",
                                                            "model": model(f"{single}_item", "template_small_log_item")}}
    names[f"block.{MOD}.{single}"] = noun
    # each log in the block drops one
    files[f"data/{MOD}/loot_table/blocks/{single}.json"] = {
        "type": "minecraft:block",
        "pools": [{"rolls": 1.0, "conditions": [
            {"condition": "minecraft:block_state_property", "block": f"{MOD}:{single}", "properties": {f"log_{i}": "true"}},
            {"condition": "minecraft:survives_explosion"}],
            "entries": [{"type": "minecraft:item", "name": f"{MOD}:{single}"}]} for i in range(4)],
        "random_sequence": f"{MOD}:blocks/{single}"}

    # the fence: the post unless it runs straight through, an arm to each side it joins
    post, side, straight = (model(f"{fence}_{n}", f"template_small_log_fence_{n}") for n in ("post", "side", "straight"))
    parts = [{"when": {"up": "true"}, "apply": {"model": post}}]
    for direction, y in (("north", 0), ("east", 90), ("south", 180), ("west", 270)):
        arm = {"model": side}
        if y:
            arm["y"] = y
        parts.append({"when": {"up": "true", direction: "true"}, "apply": arm})
    parts.append({"when": {"up": "false", "north": "true"}, "apply": {"model": straight}})
    parts.append({"when": {"up": "false", "east": "true"}, "apply": {"model": straight, "y": 90}})
    files[f"assets/{MOD}/blockstates/{fence}.json"] = {"multipart": parts}
    files[f"assets/{MOD}/items/{fence}.json"] = {"model": {"type": "minecraft:model",
                                                           "model": model(f"{fence}_inventory", "template_small_log_fence_inventory")}}
    names[f"block.{MOD}.{fence}"] = noun + " Fence"
    files[f"data/{MOD}/loot_table/blocks/{fence}.json"] = loot(fence)

    conditions = [{"condition": "fabric:all_mods_loaded", "values": [mod]}] if mod else None

    def recipe(name, content):
        if conditions:  # only while the mod that adds the log is installed
            content["fabric:load_conditions"] = conditions
        files[f"data/{MOD}/recipe/{name}.json"] = content

    shaped = lambda pattern, result, count: {  # noqa: E731
        "type": "minecraft:crafting_shaped", "category": "building", "key": {"#": f"{MOD}:{single}"},
        "pattern": pattern, "result": {"count": count, "id": f"{MOD}:{result}"}}
    # One log cuts into four (at the stonecutter: one log alone in the crafting grid makes planks).
    recipe(f"{single}_from_stonecutting", {"type": "minecraft:stonecutting", "ingredient": source,
                                           "result": {"count": 4, "id": f"{MOD}:{single}"}})
    recipe(f"{full}_from_{SINGLE[kind]}s", shaped(["##", "##"], full, 1))
    recipe(fence, shaped(["###"], fence, 3))
    axe += [f"{MOD}:{single}", f"{MOD}:{fence}"]
    return fence


def generated_files():
    """-> {path inside the jar: JSON object}"""
    files = {f"assets/{MOD}/models/block/template_small_logs.json": template_model(),
             f"assets/{MOD}/models/block/template_small_logs_corner.json": template(lying_elements(corner_boxes(), []))}
    for z, x in POINTING:
        files[f"assets/{MOD}/models/block/template_small_logs_corner_{z}_{x}.json"] = template(
            lying_elements(corner_boxes((z, x)), []))
    for course, side, half in END_PIECES:
        pointing = (half, side) if course == "x" else (side, half)
        files[f"assets/{MOD}/models/block/template_small_logs_end_{course}_{side}_{half}.json"] = template(
            lying_elements(end_boxes(course, side, half), corner_boxes(pointing)))
    names, axe, singles, fences = {}, [], [], []
    single_files(files)
    for wood, kind, log, stripped_log, display, mod in WOODS:
        for source, stripped in ((log, False), (stripped_log, True)):
            if source is None:
                continue
            block = f"{'stripped_' if stripped else ''}{wood}_{kind}"
            model = f"{MOD}:block/{block}"
            textures = {"end": texture(source, "_top"), "side": texture(source)}
            parts = [
                {"when": {"corner": "none", "axis": "x"}, "apply": {"model": model, "x": 90, "y": 90}},
                {"when": {"corner": "none", "axis": "y"}, "apply": {"model": model}},
                {"when": {"corner": "none", "axis": "z"}, "apply": {"model": model, "x": 90}},
                {"when": {"corner": "junction"}, "apply": {"model": model + "_corner"}},
            ] + [{"when": {"corner": f"{z}_{x}"}, "apply": {"model": f"{model}_corner_{z}_{x}"}} for z, x in POINTING]
            for course, side, half in END_PIECES:
                pointing = f"{side}_{half}" if course == "z" else f"{half}_{side}"  # e.g. north_east
                parts.append({"when": {"corner": pointing, f"{course}_end": "true"},
                              "apply": {"model": f"{model}_end_{course}_{side}_{half}"}})
            files[f"assets/{MOD}/blockstates/{block}.json"] = {"multipart": parts}
            files[f"assets/{MOD}/models/block/{block}.json"] = {
                "parent": f"{MOD}:block/template_small_logs", "textures": textures}
            for part in (["corner"] + [f"corner_{z}_{x}" for z, x in POINTING]
                         + [f"end_{c}_{sd}_{h}" for c, sd, h in END_PIECES]):
                files[f"assets/{MOD}/models/block/{block}_{part}.json"] = {
                    "parent": f"{MOD}:block/template_small_logs_{part}", "textures": textures}
            files[f"assets/{MOD}/items/{block}.json"] = {"model": {"type": "minecraft:model", "model": model}}
            names[f"block.{MOD}.{block}"] = f"Small {'Stripped ' if stripped else ''}{display} {NOUNS[kind]}"
            recipe = {"type": "minecraft:stonecutting", "ingredient": source,
                      "result": {"count": 1, "id": f"{MOD}:{block}"}}
            if mod:  # only while the mod that adds the log is installed
                recipe["fabric:load_conditions"] = [{"condition": "fabric:all_mods_loaded", "values": [mod]}]
            files[f"data/{MOD}/recipe/{block}_from_stonecutting.json"] = recipe
            files[f"data/{MOD}/loot_table/blocks/{block}.json"] = {
                "type": "minecraft:block",
                "pools": [{"rolls": 1.0, "conditions": [{"condition": "minecraft:survives_explosion"}],
                           "entries": [{"type": "minecraft:item", "name": f"{MOD}:{block}"}]}],
                "random_sequence": f"{MOD}:blocks/{block}"}
            axe.append(f"{MOD}:{block}")
            fences.append(f"{MOD}:" + single_blocks(files, names, singles, wood, kind, source, stripped, display, mod, textures))
    sod_files(files, names, axe)  # (axe so far: the small logs blocks, what the sod roof is made of)
    axe += singles
    for tag in ("fences", "wooden_fences"):  # so that fences join them and leads tie to them
        files[f"data/minecraft/tags/block/{tag}.json"] = {"replace": False, "values": fences}
    files[f"assets/{MOD}/lang/en_us.json"] = names
    files["data/minecraft/tags/block/mineable/axe.json"] = {"replace": False, "values": axe}
    return files


def fabric_modules():
    """Unpack the Fabric API modules the mod compiles against from the pack's Fabric API jar."""
    with open(os.path.join(ROOT, "pack", "lock.json"), encoding="utf-8") as f:
        entry = json.load(f)["files"]["fabric-api"]
    jar = glob.glob(os.path.join(CACHE, "downloads", "*" + entry["filename"]))
    if not jar:
        raise SystemExit("Fabric API is not downloaded yet: run python tools/build_pack.py build first")
    out = os.path.join(CACHE, MOD, "fabric-" + entry["version"].replace("+", "_"))
    have = [os.path.basename(p) for p in glob.glob(os.path.join(out, "*.jar"))]
    if not all(any(n.startswith(m) for n in have) for m in FABRIC_MODULES):
        os.makedirs(out, exist_ok=True)
        with zipfile.ZipFile(jar[0]) as z:
            for name in z.namelist():
                if name.endswith(".jar") and os.path.basename(name).startswith(FABRIC_MODULES):
                    with open(os.path.join(out, os.path.basename(name)), "wb") as f:
                        f.write(z.read(name))
    return sorted(glob.glob(os.path.join(out, "*.jar")))


def main():
    with open(os.path.join(ROOT, "pack", "manifest.toml"), "rb") as f:
        pack = tomllib.load(f)["pack"]
    mc = pack["minecraft"]
    libs = os.path.join(CACHE, "minecraft", mc, "unpacked")
    loader = os.path.join(CACHE, "fabric", f"fabric-loader-{pack['fabric_loader']}.jar")
    if not os.path.isdir(libs) or not os.path.exists(loader):
        raise SystemExit("Minecraft is not downloaded yet: run python tools/build_zshim.py first")
    # The client jar instead of the server's: the grass tint (SmallLogsClient) is client code.
    manifest = build_zshim.get_json("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
    meta = build_zshim.get_json(next(v["url"] for v in manifest["versions"] if v["id"] == mc))
    client = build_zshim.download(meta["downloads"]["client"]["url"], os.path.join(CACHE, "minecraft", mc, "client.jar"))
    libraries = [p for p in glob.glob(os.path.join(libs, "**", "*.jar"), recursive=True)
                 if os.sep + "versions" + os.sep not in p]
    classpath = os.pathsep.join([client] + libraries + [loader] + fabric_modules())

    jdk = build_zshim.find_jdk()
    exe = ".exe" if os.name == "nt" else ""
    build = os.path.join(SRC, "build")
    shutil.rmtree(build, ignore_errors=True)
    classes = os.path.join(build, "classes")
    os.makedirs(classes, exist_ok=True)  # the folder itself may be in use (a shell inside it); it is empty now
    sources = glob.glob(os.path.join(SRC, "src", "**", "*.java"), recursive=True)
    subprocess.run([os.path.join(jdk, "javac" + exe), "-nowarn", "--release", "25", "-d", classes, "-cp", classpath, *sources], check=True)
    shutil.copy(os.path.join(SRC, "resources", "fabric.mod.json"), classes)
    for path, content in generated_files().items():
        dest = os.path.join(classes, path)
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        with open(dest, "w", encoding="utf-8", newline="\n") as f:
            json.dump(content, f, indent=1)
            f.write("\n")
    out = os.path.join(build, MOD + ".jar")
    subprocess.run([os.path.join(jdk, "jar" + exe), "--create", "--file", out, "-C", classes, "."], check=True)
    print("built", out)


if __name__ == "__main__":
    main()
