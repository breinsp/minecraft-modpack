"""Read generated region files and produce (1) a biome census and (2) a top-down PNG map coloured by
each biome's own grass/water colour with height shading.
Usage: worldmap.py <region_dir> <datapack_dir> <vanilla_data_root> <out_png>
"""
import sys, os, glob, json, zlib, struct, collections, math

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
region_dir, pack_dir, vanilla, out_png = sys.argv[1:5]


# ---------- minimal NBT reader ----------
class Buf:
    def __init__(self, b):
        self.b, self.i = b, 0

    def take(self, n):
        v = self.b[self.i:self.i + n]
        self.i += n
        return v

    def fmt(self, f, n):
        return struct.unpack(f, self.take(n))[0]


def read_payload(buf, t):
    if t == 1: return buf.fmt(">b", 1)
    if t == 2: return buf.fmt(">h", 2)
    if t == 3: return buf.fmt(">i", 4)
    if t == 4: return buf.fmt(">q", 8)
    if t == 5: return buf.fmt(">f", 4)
    if t == 6: return buf.fmt(">d", 8)
    if t == 7: return buf.take(buf.fmt(">i", 4))
    if t == 8: return buf.take(buf.fmt(">H", 2)).decode("utf-8", "replace")
    if t == 9:
        et, n = buf.fmt(">b", 1), buf.fmt(">i", 4)
        return [read_payload(buf, et) for _ in range(n)]
    if t == 10:
        d = {}
        while True:
            et = buf.fmt(">b", 1)
            if et == 0:
                return d
            name = buf.take(buf.fmt(">H", 2)).decode("utf-8", "replace")
            d[name] = read_payload(buf, et)
    if t == 11:
        n = buf.fmt(">i", 4)
        return struct.unpack(f">{n}i", buf.take(4 * n))
    if t == 12:
        n = buf.fmt(">i", 4)
        return struct.unpack(f">{n}Q", buf.take(8 * n))
    raise ValueError(f"bad tag {t}")


def read_nbt(data):
    buf = Buf(data)
    t = buf.fmt(">b", 1)
    buf.take(buf.fmt(">H", 2))
    return read_payload(buf, t)


def unpack(longs, bits, count):
    per, mask, out = 64 // bits, (1 << bits) - 1, []
    for l in longs:
        for k in range(per):
            out.append((l >> (k * bits)) & mask)
            if len(out) == count:
                return out
    return out + [0] * (count - len(out))


def chunks(path):
    with open(path, "rb") as f:
        data = f.read()
    if len(data) < 8192:
        return
    for i in range(1024):
        off = struct.unpack(">I", data[i * 4:i * 4 + 4])[0]
        sector, count = off >> 8, off & 0xFF
        if sector == 0:
            continue
        start = sector * 4096
        length, comp = struct.unpack(">IB", data[start:start + 5])
        raw = data[start + 5:start + 4 + length]
        if comp == 2:
            yield read_nbt(zlib.decompress(raw))
        elif comp == 3:
            yield read_nbt(raw)


# ---------- biome colours ----------
def col(v, default):
    if v is None:
        return default
    if isinstance(v, str):
        v = int(v.lstrip("#"), 16)
    return ((v >> 16) & 255, (v >> 8) & 255, v & 255)


biome_colour = {}
for root, ns_default in ((vanilla, "minecraft"), (pack_dir, None)):
    for f in glob.glob(os.path.join(root, "data", "*", "worldgen", "biome", "**", "*.json"), recursive=True):
        rel = os.path.relpath(f, os.path.join(root, "data")).replace("\\", "/")
        ns, rest = rel.split("/", 1)
        name = ns + ":" + rest[len("worldgen/biome/"):-5]
        b = json.load(open(f, encoding="utf-8"))
        e = b.get("effects", {})
        t = b.get("temperature", 0.8)
        fallback = (140, 180, 90) if t > 0.3 else (150, 170, 150)
        biome_colour[name] = (col(e.get("grass_color"), fallback), col(e.get("water_color"), (63, 118, 228)), t)

# ---------- scan ----------
census = collections.Counter()
cols = {}  # (x, z) block -> (height, floor, biome)
n_chunks = 0
heights = []
files = glob.glob(os.path.join(region_dir, "*.mca"))
for path in files:
    for c in chunks(path):
        if c.get("Status") != "minecraft:full":
            continue
        n_chunks += 1
        cx, cz, ymin = c["xPos"], c["zPos"], c.get("yPos", -4) * 16
        sections = {s["Y"]: s for s in c.get("sections", []) if "biomes" in s}
        decoded = {}
        for y, s in sections.items():
            pal = s["biomes"]["palette"]
            if len(pal) == 1:
                census[pal[0]] += 64
                decoded[y] = (pal, None)
            else:
                idx = unpack(s["biomes"]["data"], max(1, (len(pal) - 1).bit_length()), 64)
                for k in idx:
                    census[pal[k]] += 1
                decoded[y] = (pal, idx)
        hm = c.get("Heightmaps", {})
        if "WORLD_SURFACE" not in hm:
            continue
        # bits per entry depend on the world height (Lithosphere raises it), so derive them from the array size
        hbits = 64 // math.ceil(256 / len(hm["WORLD_SURFACE"]))
        surf = unpack(hm["WORLD_SURFACE"], hbits, 256)
        floor = unpack(hm["OCEAN_FLOOR"], hbits, 256) if "OCEAN_FLOOR" in hm else surf
        for k in range(256):
            x, z = k & 15, k >> 4
            h = surf[k] + ymin - 1
            sy = h >> 4
            biome = None
            if sy in decoded:
                pal, idx = decoded[sy]
                biome = pal[0] if idx is None else pal[idx[((h & 15) >> 2) * 16 + (z >> 2) * 4 + (x >> 2)]]
            cols[(cx * 16 + x, cz * 16 + z)] = (h, floor[k] + ymin - 1, biome)
            heights.append(h)

print(f"{len(files)} region files, {n_chunks} fully generated chunks, {len(cols)} surface columns")
total = sum(census.values())
ns_count = collections.Counter()
for b, n in census.items():
    ns_count[b.split(":")[0]] += n
print("biome volume by namespace:", {k: f"{100 * v / total:.1f}%" for k, v in ns_count.most_common()})
print(f"{len(census)} distinct biomes; top 30 by volume:")
for b, n in census.most_common(30):
    print(f"  {100 * n / total:5.1f}%  {b}")
if heights:
    heights.sort()
    q = lambda p: heights[int(p * (len(heights) - 1))]
    land = sum(1 for h in heights if h > 62)
    top = sum(1 for h in heights if h >= 508)
    print(f"columns at the world ceiling (y>=508): {top} ({100 * top / max(1, land):.2f}% of land)")
    print(f"surface height: min {heights[0]}, 10% {q(.1)}, median {q(.5)}, 90% {q(.9)}, 99% {q(.99)}, max {heights[-1]}; land share {100 * land / len(heights):.0f}%")
if os.environ.get("DUMP"):
    import pickle
    with open(os.environ["DUMP"], "wb") as f:
        pickle.dump(cols, f)
surface_biomes = collections.Counter(v[2] for v in cols.values())
print("top 25 surface biomes:")
for b, n in surface_biomes.most_common(25):
    print(f"  {100 * n / len(cols):5.1f}%  {b}")

# ---------- render ----------
if cols:
    xs, zs = [k[0] for k in cols], [k[1] for k in cols]
    x0, x1, z0, z1 = min(xs), max(xs), min(zs), max(zs)
    w, h = x1 - x0 + 1, z1 - z0 + 1
    rows = []
    for z in range(z0, z1 + 1):
        row = bytearray([0])
        for x in range(x0, x1 + 1):
            v = cols.get((x, z))
            if v is None:
                row += b"\x10\x10\x10"
                continue
            height, floor, biome = v
            grass, water, temp = biome_colour.get(biome, ((255, 0, 255), (63, 118, 228), 0.8))
            if height <= 62 and floor < height:
                depth = min(1.0, (height - floor) / 40.0)
                r, g, b = (int(c * (1 - 0.55 * depth)) for c in water)
            else:
                r, g, b = grass
                if os.environ.get("HEIGHTMAP"):
                    # hypsometric tint: green lowland -> yellow -> brown -> grey -> white
                    ramp = [(62, (70, 140, 70)), (120, (150, 180, 90)), (200, (200, 180, 110)), (300, (150, 110, 80)),
                            (400, (160, 160, 165)), (511, (255, 255, 255))]
                    for (h0, c0), (h1, c1) in zip(ramp, ramp[1:]):
                        if height <= h1:
                            k = max(0.0, (height - h0) / (h1 - h0))
                            r, g, b = (int(a + (b2 - a) * k) for a, b2 in zip(c0, c1))
                            break
                elif height > 150:  # bare rock and snow high up
                    k = min(1.0, (height - 150) / 90.0)
                    rock = (205, 205, 210) if temp < 0.4 or height > 210 else (135, 130, 125)
                    r, g, b = (int(c * (1 - k) + rc * k) for c, rc in zip((r, g, b), rock))
                west, north = cols.get((x - 1, z)), cols.get((x, z - 1))
                slope = ((height - west[0]) if west else 0) + ((height - north[0]) if north else 0)
                shade = max(0.55, min(1.35, 1.0 + 0.09 * slope)) * (0.82 + 0.18 * min(1.0, max(0.0, (height - 62) / 160.0)))
                r, g, b = (max(0, min(255, int(c * shade))) for c in (r, g, b))
            row += bytes((r, g, b))
        rows.append(bytes(row))


    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)


    os.makedirs(os.path.dirname(out_png), exist_ok=True)
    with open(out_png, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
                + chunk(b"IDAT", zlib.compress(b"".join(rows), 6)) + chunk(b"IEND", b""))
    print(f"map written: {out_png} ({w}x{h} px, 1 px = 1 block, x {x0}..{x1}, z {z0}..{z1})")
