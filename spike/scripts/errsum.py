"""Group registry loading errors in a server log by cause. Usage: errsum.py <logfile> [examples_per_cause]"""
import re, sys, collections

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
text = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
per = int(sys.argv[2]) if len(sys.argv) > 2 else 3
causes = collections.defaultdict(list)
current = None
for line in text:
    m = re.search(r"Failed to parse (\S+) from pack", line)
    if m:
        current = m.group(1)
        continue
    m = re.match(r"\s*Caused by: [\w.$]+: (.*)", line)
    if m and current:
        msg = m.group(1)
        key = re.sub(r"MapLike\[.*", "MapLike[...]", msg)
        key = re.sub(r"(Input|input|in|Json|json)?:? ?\{.*", "{...}", key)[:230]
        causes[key].append((current, msg))
        current = None
unbound = [l for l in text if "Unbound values in registry" in l]
print(f"{sum(len(v) for v in causes.values())} elements failed to parse, {len(causes)} distinct causes")
for key, items in sorted(causes.items(), key=lambda kv: -len(kv[1])):
    kinds = collections.Counter(re.sub(r"/[^/]*$", "", e[0]) for e in items)
    print(f"\n{len(items):4}x {key}")
    print("      where:", dict(kinds.most_common(6)))
    for e, msg in items[:per]:
        print(f"      e.g. {e}: {msg[:420]}")
for l in unbound:
    m = re.search(r"registry ResourceKey\[minecraft:root / ([^\]]+)\]: \[(.*)\]", l)
    if m:
        names = m.group(2).split(", ")
        print(f"\nunbound in {m.group(1)}: {len(names)} e.g. {names[:4]}")
