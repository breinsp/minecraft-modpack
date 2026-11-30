"""Compare two generated worlds chunk by chunk: a reference (original data pack on its native
Minecraft version) and a port. Reports surface biome agreement, height statistics per biome,
blocks reaching the sky, and which block types occur in how many chunks in each world.

Usage: compare_worlds.py <ref_region_dir> <port_region_dir> <out_json>
"""
import sys, os, glob, json, zlib, struct, math, collections
from concurrent.futures import ProcessPoolExecutor


# ---------- minimal NBT / region reader ----------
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


def read_region(path):
    """-> {(cx, cz): (surface[256], floor[256], biome[256], blockset)} for fully generated chunks"""
    out = {}
    with open(path, "rb") as f:
        data = f.read()
    if len(data) < 8192:
        return out
    for i in range(1024):
        off = struct.unpack(">I", data[i * 4:i * 4 + 4])[0]
        if off >> 8 == 0:
            continue
        start = (off >> 8) * 4096
        length, comp = struct.unpack(">IB", data[start:start + 5])
        raw = data[start + 5:start + 4 + length]
        if comp == 2:
            c = read_nbt(zlib.decompress(raw))
        elif comp == 3:
            c = read_nbt(raw)
        else:
            continue
        hm = c.get("Heightmaps", {})
        if c.get("Status") != "minecraft:full" or "WORLD_SURFACE" not in hm:
            continue
        ymin = c.get("yPos", -4) * 16
        bits = 64 // math.ceil(256 / len(hm["WORLD_SURFACE"]))
        surf = [v + ymin - 1 for v in unpack(hm["WORLD_SURFACE"], bits, 256)]
        floor = [v + ymin - 1 for v in unpack(hm["OCEAN_FLOOR"], bits, 256)] if "OCEAN_FLOOR" in hm else surf
        decoded, blocks = {}, set()
        for s in c.get("sections", []):
            bs = s.get("block_states")
            if bs:
                blocks.update(p["Name"] for p in bs["palette"])
            if "biomes" in s:
                pal = s["biomes"]["palette"]
                decoded[s["Y"]] = (pal, None if len(pal) == 1 else
                                   unpack(s["biomes"]["data"], max(1, (len(pal) - 1).bit_length()), 64))
        biome = []
        for k in range(256):
            x, z, h = k & 15, k >> 4, surf[k]
            d = decoded.get(h >> 4)
            if d is None:
                biome.append(None)
            else:
                pal, idx = d
                biome.append(pal[0] if idx is None else pal[idx[((h & 15) >> 2) * 16 + (z >> 2) * 4 + (x >> 2)]])
        out[(c["xPos"], c["zPos"])] = (surf, floor, biome, blocks)
    return out


def compare_region(args):
    ref_path, port_path = args
    A, B = read_region(ref_path), read_region(port_path)
    res = {"chunks": 0, "cols": 0, "same_biome": 0, "mismatch": collections.Counter(),
           "biome": {}, "blocks_ref": collections.Counter(), "blocks_port": collections.Counter(),
           "area_blocks": {}, "only_ref": len(A.keys() - B.keys()), "only_port": len(B.keys() - A.keys())}
    for key in A.keys() & B.keys():
        (s1, f1, b1, k1), (s2, f2, b2, k2) = A[key], B[key]
        res["chunks"] += 1
        band = round(key[1] * 16 / 1000) * 1000
        ab = res["area_blocks"].setdefault(band, [collections.Counter(), collections.Counter(), 0])
        ab[0].update(k1); ab[1].update(k2); ab[2] += 1
        res["blocks_ref"].update(k1); res["blocks_port"].update(k2)
        for i in range(256):
            res["cols"] += 1
            if b1[i] == b2[i]:
                res["same_biome"] += 1
            else:
                res["mismatch"][(b1[i], b2[i])] += 1
            st = res["biome"].setdefault(b1[i], [0, 0, 0, 0, 0, -999, -999, 0, 0, 0])
            st[0] += 1
            st[1] += f1[i]; st[2] += f2[i]; st[3] += s1[i]; st[4] += s2[i]
            st[5] = max(st[5], s1[i]); st[6] = max(st[6], s2[i])
            st[7] += f1[i] == f2[i]
            st[8] += s1[i] >= 400; st[9] += s2[i] >= 400
    return res


def main():
    ref_dir, port_dir, out_json = sys.argv[1:4]
    names = sorted({os.path.basename(p) for p in glob.glob(os.path.join(ref_dir, "*.mca"))}
                   & {os.path.basename(p) for p in glob.glob(os.path.join(port_dir, "*.mca"))})
    tasks = [(os.path.join(ref_dir, n), os.path.join(port_dir, n)) for n in names]
    total = {"chunks": 0, "cols": 0, "same_biome": 0, "only_ref": 0, "only_port": 0}
    mismatch, biome = collections.Counter(), {}
    blocks_ref, blocks_port, area = collections.Counter(), collections.Counter(), {}
    with ProcessPoolExecutor(max_workers=12) as ex:
        for r in ex.map(compare_region, tasks):
            for k in total:
                total[k] += r[k]
            mismatch.update(r["mismatch"]); blocks_ref.update(r["blocks_ref"]); blocks_port.update(r["blocks_port"])
            for b, st in r["biome"].items():
                t = biome.setdefault(b, [0, 0, 0, 0, 0, -999, -999, 0, 0, 0])
                for i in (0, 1, 2, 3, 4, 7, 8, 9):
                    t[i] += st[i]
                t[5], t[6] = max(t[5], st[5]), max(t[6], st[6])
            for band, (c1, c2, n) in r["area_blocks"].items():
                a = area.setdefault(band, [collections.Counter(), collections.Counter(), 0])
                a[0].update(c1); a[1].update(c2); a[2] += n

    out = sys.stdout
    out.reconfigure(encoding="utf-8", errors="replace")
    n = max(1, total["cols"])
    print(f"{len(tasks)} region files, {total['chunks']} chunks present in both "
          f"(only reference {total['only_ref']}, only port {total['only_port']}), {total['cols']} columns")
    print(f"same surface biome: {100 * total['same_biome'] / n:.4f}%")
    for (a, b), c in mismatch.most_common(8):
        print(f"   biome mismatch {a} -> {b}: {c}")
    print(f"\n{len(biome)} surface biomes seen. Per biome: columns, mean solid height ref/port, mean top ref/port, "
          f"max top ref/port, identical solid height %, columns with top >= 400 ref/port")
    flagged = []
    for b, st in sorted(biome.items(), key=lambda kv: -kv[1][0]):
        m = st[0]
        df, dt = st[2] / m - st[1] / m, st[4] / m - st[3] / m
        flag = ""
        if abs(df) > 1.5 or abs(dt) > 1.5 or abs(st[6] - st[5]) > 12 or st[9] != st[8]:
            flag = "  <-- CHECK"
            flagged.append(b)
        print(f"  {str(b).replace('still_life:', ''):42} {m:8} | {st[1] / m:6.1f} {st[2] / m:6.1f} | {st[3] / m:6.1f} {st[4] / m:6.1f} | "
              f"{st[5]:4} {st[6]:4} | {100 * st[7] / m:5.1f}% | {st[8]} {st[9]}{flag}")
    print(f"\nblock types: reference {len(blocks_ref)}, port {len(blocks_port)}")
    only_ref = sorted(set(blocks_ref) - set(blocks_port), key=lambda k: -blocks_ref[k])
    only_port = sorted(set(blocks_port) - set(blocks_ref), key=lambda k: -blocks_port[k])
    print("  only in reference:", [(k.replace("minecraft:", ""), blocks_ref[k]) for k in only_ref][:30])
    print("  only in port:     ", [(k.replace("minecraft:", ""), blocks_port[k]) for k in only_port][:30])
    odd = []
    for k in set(blocks_ref) & set(blocks_port):
        a, b = blocks_ref[k], blocks_port[k]
        if max(a, b) >= 25 and (a / b > 1.35 or b / a > 1.35):
            odd.append((abs(math.log(a / b)), k, a, b))
    print("  chunk counts differing by more than 35% (block, chunks ref, chunks port):")
    for _, k, a, b in sorted(odd, reverse=True)[:40]:
        print(f"     {k.replace('minecraft:', ''):34} {a:6} {b:6}")
    print("\nper latitude band (z): chunks, block types ref/port, biggest differences")
    for band in sorted(area):
        c1, c2, m = area[band]
        diffs = []
        for k in set(c1) | set(c2):
            a, b = c1.get(k, 0), c2.get(k, 0)
            if max(a, b) >= 15 and (min(a, b) == 0 or a / b > 1.5 or b / a > 1.5):
                diffs.append((abs(a - b), k.replace("minecraft:", ""), a, b))
        print(f"  z={band:7}: {m:5} chunks, {len(c1):3}/{len(c2):3} block types; " +
              ", ".join(f"{k} {a}/{b}" for _, k, a, b in sorted(diffs, reverse=True)[:6]))
    json.dump({"total": total, "flagged_biomes": [str(b) for b in flagged],
               "biomes": {str(b): st for b, st in biome.items()},
               "blocks_only_ref": only_ref, "blocks_only_port": only_port}, open(out_json, "w"), indent=1)
    print(f"\nflagged biomes: {flagged}")


if __name__ == "__main__":
    main()
