"""Extract vanilla worldgen data from two server jars and summarise structural JSON differences
between same-named files, to learn what a data pack port has to change.
Usage: schemadiff.py <old_jar> <new_jar> <out_old_dir> <out_new_dir>
"""
import sys, json, zipfile, os, collections

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
old_jar, new_jar, out_old, out_new = sys.argv[1:5]
RENAMES = {} if len(sys.argv) > 5 else {"configured_feature": "feature", "configured_carver": "carver"}
KEEP = ("data/minecraft/worldgen/", "data/minecraft/dimension", "data/minecraft/tags/worldgen/",
        "data/minecraft/wolf_variant/", "data/minecraft/tags/block/", "data/minecraft/tags/entity_type/")


def extract(jar, out):
    z = zipfile.ZipFile(jar)
    files = {}
    for n in z.namelist():
        if n.endswith(".json") and n.startswith(KEEP):
            dest = os.path.join(out, n)
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            data = z.read(n)
            with open(dest, "wb") as f:
                f.write(data)
            files[n] = json.loads(data)
    return files


def shape(v):
    if isinstance(v, dict):
        return "obj"
    if isinstance(v, list):
        return "list"
    if isinstance(v, bool):
        return "bool"
    if isinstance(v, (int, float)):
        return "num"
    return "str"


def walk(a, b, path, ctx, out):
    """ctx = nearest enclosing 'type' value, to group differences by feature/placement type."""
    if isinstance(a, dict) and isinstance(b, dict):
        t = a.get("type") if isinstance(a.get("type"), str) else None
        tb = b.get("type") if isinstance(b.get("type"), str) else None
        if t != tb:
            out[(ctx, path, f"type {t} -> {tb}")] += 1
        c = t or ctx
        for k in a.keys() - b.keys():
            out[(c, path + "." + k, f"REMOVED ({shape(a[k])})")] += 1
        for k in b.keys() - a.keys():
            out[(c, path + "." + k, f"ADDED ({shape(b[k])}) e.g. {json.dumps(b[k])[:70]}")] += 1
        for k in a.keys() & b.keys():
            walk(a[k], b[k], path + "." + k, c, out)
    elif isinstance(a, list) and isinstance(b, list):
        for x, y in zip(a, b):
            walk(x, y, path + "[]", ctx, out)
    elif shape(a) != shape(b):
        out[(ctx, path, f"SHAPE {shape(a)} -> {shape(b)} e.g. {json.dumps(a)[:50]} -> {json.dumps(b)[:70]}")] += 1


old, new = extract(old_jar, out_old), extract(new_jar, out_new)
groups = collections.defaultdict(lambda: collections.Counter())
paired = collections.Counter()
for name, a in old.items():
    parts = name.split("/")
    kind = parts[3] if parts[2] == "worldgen" else parts[2]
    newname = "/".join(RENAMES.get(p, p) if i == 3 else p for i, p in enumerate(parts))
    if newname in new:
        paired[kind] += 1
        walk(a, new[newname], "", None, groups[kind])
for kind in sorted(groups):
    print(f"\n##### {kind}: {paired[kind]} paired files, {len(groups[kind])} kinds of difference")
    for (ctx, path, what), n in sorted(groups[kind].items(), key=lambda kv: -kv[1])[:45]:
        print(f"  {n:4}x [{ctx}] {path}: {what}")
print("\nkinds without any difference:", [k for k in paired if k not in groups])
