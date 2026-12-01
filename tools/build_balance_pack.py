"""Generate the Stillwild balance data pack from the mods that are actually in the pack.

  python tools/build_balance_pack.py [out_dir]

Reads the villager trades and chest loot of vanilla and of every mod jar in dist/server/mods and
writes a world data pack (default: dist/server/world/datapacks/stillwild_balance) that

  * stops mod villagers from paying more emeralds for an item than the vanilla economy does, and
    closes every loop where an item can be bought from one villager and sold to another at a gain;
  * reprices or removes a few sales that hand out end-game items for pocket money;
  * adds trades for items of the pack's mods to fitting vanilla professions, at prices in line
    with comparable vanilla trades;
  * thins out the few structure chests that give far more end-game loot than anything in vanilla.

Every change is listed in dist/balance-report.txt. The pack is generated, not committed: most of
its files are adjusted copies of files that belong to the mods. The rules live in this script.
"""
import glob, json, math, os, re, shutil, sys, tomllib, zipfile
from collections import Counter, defaultdict

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
EMERALD = "minecraft:emerald"

# --------------------------------------------------------------------------------------------- rules

# What an item is worth to a villager, in emeralds, where vanilla has no trade to copy the rate from.
MATERIAL_VALUE = {
    "minecraft:redstone": 1 / 8,
    "minecraft:lapis_lazuli": 1 / 4,
    "minecraft:copper_ingot": 1 / 8,
    "minecraft:iron_chain": 1 / 4,
    "minecraft:shears": 1 / 2,
    "minecraft:bone": 1 / 16,
}

# A villager never pays more than this share of the cheapest price any villager sells the item for.
# The margin keeps the loop closed under the discounts players can earn (hero of the village, cures).
RESALE_SHARE = 0.5

DROP = "drop"
# Sales that are out of line with the rest of the game. price is in emeralds for the whole stack.
SELL_FIXES = {
    # The enchanted golden apple cannot be crafted; it stays a find, not a purchase.
    "mca:adventurer/1/enchanted_golden_apple": DROP,
    "mca:adventurer/1/diamond": {"price": 24, "max_uses": 3},
    "mca:adventurer/1/golden_apple": {"price": 12, "max_uses": 4},
}

SELL_XP = {1: 1, 2: 5, 3: 10, 4: 15, 5: 30}
BUY_XP = {1: 2, 2: 10, 3: 20, 4: 30, 5: 30}

# New trades for items of the pack's mods. (profession, level, name, wants, extra wants, gives, max uses)
# Prices follow the nearest vanilla trade: maps cost 7 to 14 emeralds and a compass, a saddle 6,
# an ender pearl 5, cooked meat is 5 for an emerald, raw meat and fish sell at 7 to 15 for one.
NEW_TRADES = [
    ("cleric", 3, "emerald_return_scroll", (8, EMERALD), None, (1, "waystones:return_scroll"), 6),
    ("cleric", 4, "emerald_warp_scroll", (16, EMERALD), None, (1, "waystones:warp_scroll"), 4),
    ("cleric", 5, "emerald_warp_stone", (48, EMERALD), None, (1, "waystones:warp_stone"), 1),
    ("cartographer", 3, "emerald_and_compass_natures_compass", (10, EMERALD), (1, "minecraft:compass"), (1, "naturescompass:naturescompass"), 3),
    ("cartographer", 4, "emerald_and_compass_explorers_compass", (20, EMERALD), (1, "minecraft:compass"), (1, "explorerscompass:explorerscompass"), 3),
    ("leatherworker", 4, "emerald_travelers_backpack", (28, EMERALD), None, (1, "travelersbackpack:standard"), 1),
    ("leatherworker", 2, "hide_emerald", (8, "naturalist:hide"), None, (1, EMERALD), 16),
    ("leatherworker", 3, "fur_emerald", (6, "naturalist:fur"), None, (1, EMERALD), 16),
    ("butcher", 2, "venison_emerald", (8, "naturalist:venison"), None, (1, EMERALD), 16),
    ("butcher", 2, "bushmeat_emerald", (10, "naturalist:bushmeat"), None, (1, EMERALD), 16),
    ("butcher", 3, "emerald_cooked_venison", (1, EMERALD), None, (4, "naturalist:cooked_venison"), 16),
    ("fisherman", 2, "bass_emerald", (12, "naturalist:bass"), None, (1, EMERALD), 16),
    ("fisherman", 3, "catfish_emerald", (8, "naturalist:catfish"), None, (1, EMERALD), 16),
    ("fletcher", 3, "antler_emerald", (3, "naturalist:antler"), None, (1, EMERALD), 12),
    ("shepherd", 3, "emerald_rug", (4, EMERALD), None, (1, "farmhouse_decorations:rug_3x_3"), 12),
    ("shepherd", 4, "emerald_curtains", (3, EMERALD), None, (1, "farmhouse_decorations:curtains_1w"), 12),
    ("wandering_trader", "uncommon", "emerald_gramophone", (12, EMERALD), None, (1, "farmhouse_decorations:gramophone"), 1),
    ("wandering_trader", "uncommon", "emerald_cuckoo_clock", (10, EMERALD), None, (1, "farmhouse_decorations:cuckoo_clock"), 1),
    ("wandering_trader", "uncommon", "emerald_piano", (16, EMERALD), None, (1, "farmhouse_decorations:piano"), 1),
    ("wandering_trader", "common", "emerald_rocking_chair", (6, EMERALD), None, (1, "farmhouse_decorations:rocking_chair"), 2),
]


def loot_caps(table_id):
    """Most of an item a single chest of a mod structure may hold on average: item or prefix -> cap."""
    path = table_id.split(":", 1)[1]
    guarded = any(w in path for w in ("boss", "vault", "ominous"))
    nether = any(w in path for w in ("nether", "piglin", "bastion", "fort"))
    caps = {
        "minecraft:enchanted_golden_apple": 0.25 if guarded else 0.08,   # vanilla: 0.03 to 0.08, ominous vault 0.22
        "minecraft:totem_of_undying": 0.34,
        "minecraft:netherite_upgrade_smithing_template": 0.67 if nether else 0.34,
        "minecraft:netherite_ingot": 0.4 if nether else 0.2,              # vanilla bastion treasure: 0.4
        "minecraft:heavy_core": 0.1,                                     # vanilla ominous vault: 0.08
        "minecraft:diamond_block": 0.3,
    }
    for piece in NETHERITE_GEAR:                                         # finished netherite gear is never loot in vanilla
        caps["minecraft:netherite_" + piece] = 0.1
    return caps


NETHERITE_GEAR = ("sword", "axe", "pickaxe", "shovel", "hoe", "spear", "helmet", "chestplate", "leggings", "boots")
# A chest is only touched when it holds clearly more than the cap, not for a difference nobody would notice.
LOOT_TOLERANCE = 1.5


# ------------------------------------------------------------------------------------------- reading

def manifest():
    with open(os.path.join(ROOT, "pack", "manifest.toml"), "rb") as f:
        return tomllib.load(f)


def sources():
    """[(label, ZipFile, is_vanilla)]: vanilla first, then every mod jar of the server set."""
    mc = manifest()["pack"]["minecraft"]
    inner = glob.glob(os.path.join(ROOT, ".cache", "minecraft", mc, "unpacked", "META-INF", "versions", "*", "server-*.jar"))
    if not inner:
        sys.exit("The unpacked Minecraft server jar is missing. Run tools/build_zshim.py first.")
    jars = sorted(glob.glob(os.path.join(ROOT, "dist", "server", "mods", "*.jar")))
    if not jars:
        sys.exit("dist/server/mods is empty. Run tools/build_pack.py build first.")
    out = [("minecraft", zipfile.ZipFile(inner[0]), True)]
    out += [(os.path.basename(j), zipfile.ZipFile(j), False) for j in jars]
    return out


def read_all(srcs, kind):
    """{id: (json, label, is_vanilla)} for data/<ns>/<kind>/<path>.json; later sources win, as in the game."""
    found = {}
    pattern = re.compile(r"data/([^/]+)/" + re.escape(kind) + r"/(.+)\.json$")
    for label, z, vanilla in srcs:
        for name in z.namelist():
            m = pattern.match(name)
            if m:
                try:
                    found[f"{m.group(1)}:{m.group(2)}"] = (json.loads(z.read(name)), label, vanilla)
                except ValueError:
                    pass
    return found


def known_items(srcs):
    ids = set()
    client = glob.glob(os.path.join(ROOT, ".cache", "minecraft", manifest()["pack"]["minecraft"], "client.jar"))
    zips = [z for _, z, _ in srcs] + [zipfile.ZipFile(c) for c in client]
    for z in zips:
        for name in z.namelist():
            m = re.match(r"assets/([^/]+)/items/([^/]+)\.json$", name)
            if m:
                ids.add(f"{m.group(1)}:{m.group(2)}")
    return ids, bool(client)


# -------------------------------------------------------------------------------------------- trades

def amount(stack):
    c = stack.get("count", 1)
    return float(c) if isinstance(c, (int, float)) else None


def is_buy(t):
    """The villager pays emeralds for one kind of item."""
    return (t.get("gives", {}).get("id") == EMERALD and "additional_wants" not in t
            and t.get("wants", {}).get("id") not in (None, EMERALD)
            and amount(t["wants"]) and amount(t["gives"]))


def is_sell(t):
    """The villager sells one kind of item for emeralds only."""
    return (t.get("wants", {}).get("id") == EMERALD and "additional_wants" not in t
            and t.get("gives", {}).get("id") not in (None, EMERALD)
            and amount(t["wants"]) and amount(t["gives"]))


def short(item):
    return item.replace("minecraft:", "")


def describe(t):
    def stack(s):
        return f"{int(amount(s) or 0) or '?'} {short(s.get('id', '?'))}"
    extra = f" + {stack(t['additional_wants'])}" if "additional_wants" in t else ""
    return f"{stack(t['wants'])}{extra} -> {stack(t['gives'])}"


def balance_trades(trades, report):
    changed, dropped = {}, set()

    # 1. Sales that are out of line.
    for tid, fix in SELL_FIXES.items():
        if tid not in trades:
            continue
        t = json.loads(json.dumps(trades[tid][0]))
        before = describe(t)
        if fix == DROP:
            dropped.add(tid)
            report.append(f"removed   {tid:58} {before}")
            continue
        t["wants"]["count"] = float(fix["price"])
        t["max_uses"] = float(fix["max_uses"])
        changed[tid] = t
        report.append(f"repriced  {tid:58} {before}  =>  {describe(t)}, {fix['max_uses']} uses")

    def current(tid):
        return changed.get(tid, trades[tid][0])

    live = [tid for tid in trades if tid not in dropped]

    # 2. What vanilla pays for an item, and the cheapest anyone sells it for.
    vanilla_buy = {}
    for tid in live:
        t, _, vanilla = trades[tid]
        if vanilla and is_buy(t):
            rate = amount(t["gives"]) / amount(t["wants"])
            vanilla_buy[t["wants"]["id"]] = max(rate, vanilla_buy.get(t["wants"]["id"], 0))

    def cheapest_sale():
        low = {}
        for tid in live:
            t = current(tid)
            if is_sell(t):
                price = amount(t["wants"]) / amount(t["gives"])
                item = t["gives"]["id"]
                if item not in low or price < low[item][0]:
                    low[item] = (price, tid)
        return low

    low = cheapest_sale()

    # 3. Mod villagers pay no more than vanilla does, and never enough to resell at a gain.
    for tid in sorted(live):
        t, label, vanilla = trades[tid]
        if vanilla or not is_buy(t):
            continue
        item = t["wants"]["id"]
        rate = amount(t["gives"]) / amount(t["wants"])
        caps = []
        if item in vanilla_buy:
            caps.append((vanilla_buy[item], "the vanilla rate"))
        elif item in MATERIAL_VALUE:
            caps.append((MATERIAL_VALUE[item], "its material value"))
        if item in low:
            caps.append((RESALE_SHARE * low[item][0], f"half of what {low[item][1]} sells it for"))
        if not caps:
            report.append(f"kept      {tid:58} {describe(t)}  (no vanilla trade to compare with)")
            continue
        cap, why = min(caps)
        if rate <= cap * 1.001:
            continue
        new = json.loads(json.dumps(t))
        if cap >= 1:
            new["gives"]["count"] = float(max(1, math.floor(cap * amount(t["wants"]) + 1e-9)))
        else:
            new["gives"]["count"] = 1.0
            new["wants"]["count"] = float(min(64, math.ceil(1 / cap - 1e-9)))
        changed[tid] = new
        report.append(f"lowered   {tid:58} {describe(t)}  =>  {describe(new)}  ({why})")

    # 4. Whatever loop is left comes from a sale that is cheaper than a vanilla villager pays: raise the sale.
    low = cheapest_sale()
    best_buy = {}
    for tid in live:
        t = current(tid)
        if is_buy(t):
            rate = amount(t["gives"]) / amount(t["wants"])
            if rate > best_buy.get(t["wants"]["id"], (0, ""))[0]:
                best_buy[t["wants"]["id"]] = (rate, tid)
    for item, (rate, buyer) in sorted(best_buy.items()):
        if item not in low or rate <= RESALE_SHARE * low[item][0] * 1.001:
            continue
        price, seller = low[item]
        if trades[seller][2]:
            report.append(f"LOOP LEFT {seller:58} sells {short(item)} for {price:.2f}, {buyer} pays {rate:.2f} (both vanilla)")
            continue
        new = json.loads(json.dumps(current(seller)))
        before = describe(new)
        new["wants"]["count"] = float(min(64, math.ceil(rate / RESALE_SHARE * amount(new["gives"]) - 1e-9)))
        changed[seller] = new
        report.append(f"raised    {seller:58} {before}  =>  {describe(new)}  ({buyer} pays {rate:.2f} each)")

    return changed, dropped


def new_trades(items, strict_vanilla, report):
    files, tags = {}, defaultdict(list)
    for profession, level, name, wants, extra, gives, uses in NEW_TRADES:
        for _, item in (wants, gives) + ((extra,) if extra else ()):
            if item not in items and (strict_vanilla or not item.startswith("minecraft:")):
                sys.exit(f"New trade {profession}/{level}/{name} names an item that is not in the pack: {item}")
        selling = wants[1] == EMERALD
        trade = {
            "gives": {"id": gives[1], **({"count": float(gives[0])} if gives[0] != 1 else {})},
            "max_uses": float(uses),
            "reputation_discount": 0.05,
            "wants": {"count": float(wants[0]), "id": wants[1]},
        }
        if extra:
            trade["additional_wants"] = {"id": extra[1], **({"count": float(extra[0])} if extra[0] != 1 else {})}
        if isinstance(level, int):
            trade["xp"] = float((SELL_XP if selling else BUY_XP)[level])
            folder, tag = f"{profession}/{level}", f"{profession}/level_{level}"
        else:
            folder, tag = f"{profession}/{level}", f"{profession}/{level}"
        tid = f"stillwild:{folder}/{name}"
        files[tid] = trade
        tags[tag].append(tid)
        report.append(f"added     {tid:58} {describe(trade)}, {uses} uses")
    return files, tags


# ---------------------------------------------------------------------------------------------- loot

def number(v, default=1.0):
    if v is None:
        return default
    if isinstance(v, (int, float)):
        return float(v)
    if isinstance(v, dict):
        if "binomial" in v.get("type", ""):
            return number(v.get("n")) * number(v.get("p"))
        if "min" in v or "max" in v:
            return (number(v.get("min"), 0) + number(v.get("max"), 0)) / 2
        if "value" in v:
            return number(v["value"])
    return default


def chance(conditions):
    c = 1.0
    for cond in conditions or []:
        if "random_chance" in cond.get("condition", ""):
            c *= number(cond.get("chance"), 1.0)
    return c


def expected(table, tables, depth=0):
    """Average number of each item one opening of the table gives (nested tables followed)."""
    total = Counter()

    def entry(e):
        kind = e.get("type", "").replace("minecraft:", "")
        got = Counter()
        if kind == "item":
            n = 1.0
            for f in e.get("functions", []):
                if f.get("function", "").endswith("set_count"):
                    n = number(f.get("count"))
            got[e["name"]] += n
        elif kind == "loot_table" and depth < 4:
            ref = e.get("value", e.get("name"))
            if isinstance(ref, str):
                ref = tables.get(ref if ":" in ref else "minecraft:" + ref, (None,))[0]
            if isinstance(ref, dict):
                got.update(expected(ref, tables, depth + 1))
        elif kind in ("group", "sequence"):
            for child in e.get("children", []):
                got.update(entry(child))
        elif kind == "alternatives" and e.get("children"):
            got.update(entry(e["children"][0]))
        factor = chance(e.get("conditions"))
        return Counter({k: v * factor for k, v in got.items()})

    for pool in table.get("pools", []):
        entries = pool.get("entries", [])
        weight = sum(e.get("weight", 1) for e in entries) or 1
        rolls = number(pool.get("rolls")) * chance(pool.get("conditions"))
        for e in entries:
            for item, n in entry(e).items():
                total[item] += n * rolls * e.get("weight", 1) / weight
    return total


def item_entries(table):
    def walk(e):
        if e.get("type", "").replace("minecraft:", "") == "item":
            yield e
        for child in e.get("children", []):
            yield from walk(child)
    for pool in table.get("pools", []):
        for e in pool.get("entries", []):
            yield from walk(e)


def balance_loot(tables, report):
    changed = {}
    for tid in sorted(tables):
        table, label, vanilla = tables[tid]
        path = tid.split(":", 1)[1]
        if vanilla or path.startswith(("blocks/", "entities/", "equipment/")) or "/blocks/" in path or "/entities/" in path \
                or "equipment/" in path or "spawners/" in path:
            continue
        have = expected(table, tables)
        new, notes = None, []
        for key, cap in loot_caps(tid).items():
            for item in [i for i in have if i == key]:
                if have[item] <= cap * LOOT_TOLERANCE:
                    continue
                if new is None:
                    new = json.loads(json.dumps(table))
                own = [e for e in item_entries(new) if e.get("name") == item]
                if not own:
                    continue  # it comes from a nested table, which gets its own cap
                factor = round(cap / have[item], 3)
                for e in own:
                    e.setdefault("conditions", []).append({"condition": "minecraft:random_chance", "chance": factor})
                notes.append(f"{short(item)} {have[item]:.2f} -> {cap:.2f}")
        if notes:
            changed[tid] = new
            report.append(f"thinned   {tid:58} {'; '.join(notes)}   [{label[:28]}]")
    return changed


# -------------------------------------------------------------------------------------------- output

def write_json(base, relative, data):
    path = os.path.join(base, *relative.split("/"))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(data, f, indent=2)
        f.write("\n")


def main():
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "dist", "server", "world", "datapacks", "stillwild_balance")
    srcs = sources()
    trades = read_all(srcs, "villager_trade")
    tags = read_all(srcs, "tags/villager_trade")
    tables = read_all(srcs, "loot_table")
    items, have_client = known_items(srcs)

    report = []
    changed, dropped = balance_trades(trades, report)
    added, added_tags = new_trades(items, have_client, report)
    loot = balance_loot(tables, report)

    if os.path.isdir(out):
        shutil.rmtree(out)
    write_json(out, "pack.mcmeta", {"pack": {
        "description": "Stillwild: trade and loot balance, generated by tools/build_balance_pack.py",
        "min_format": [107, 0], "max_format": 107}})
    for tid, trade in {**changed, **added}.items():
        ns, path = tid.split(":", 1)
        write_json(out, f"data/{ns}/villager_trade/{path}.json", trade)
    for tag, ids in added_tags.items():
        write_json(out, f"data/minecraft/tags/villager_trade/{tag}.json", {"replace": False, "values": ids})
    for tag_id, (tag, _, _) in tags.items():
        values = tag.get("values", [])
        if any(v in dropped for v in values if isinstance(v, str)):
            ns, path = tag_id.split(":", 1)
            write_json(out, f"data/{ns}/tags/villager_trade/{path}.json",
                       {"replace": True, "values": [v for v in values if v not in dropped]})
    for tid, table in loot.items():
        ns, path = tid.split(":", 1)
        write_json(out, f"data/{ns}/loot_table/{path}.json", table)

    order = ["removed", "repriced", "lowered", "raised", "LOOP LEFT", "kept", "added", "thinned"]
    report.sort(key=lambda line: (order.index(next(o for o in order if line.startswith(o))), line))
    summary = Counter(next(o for o in order if line.startswith(o)) for line in report)
    head = [f"Stillwild balance pack: {len(trades)} trades and {len(tables)} loot tables read from {len(srcs) - 1} mods and vanilla.",
            "  ".join(f"{k}: {v}" for k, v in summary.items()), ""]
    report_path = os.path.join(ROOT, "dist", "balance-report.txt")
    with open(report_path, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(head + report) + "\n")
    print(head[0])
    print(head[1])
    print(f"written {out}")
    print(f"report  {report_path}")


if __name__ == "__main__":
    main()
