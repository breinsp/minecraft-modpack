"""Take items that do not fit the pack out of the game by removing every recipe that makes them.

At present that is the wireless terminals of Tom's Simple Storage; Create is left complete. The items
stay in the game files, but nothing crafts them any more.

This script reads the mod jars in dist/server/mods, finds every recipe whose result is one of the
listed items, and writes a "filter" into the stillwild_fixes data pack
(pack/overrides/server/world/datapacks/stillwild_fixes/pack.mcmeta). A filter hides files of the packs
below it, which is how a data pack removes a recipe. The advancements that would unlock those recipes
are hidden with them.

  python tools/limit_recipes.py

The result is committed, so the normal build does not need this script. Run it again after an update
of a listed mod, or after changing the list.
"""
import fnmatch, glob, json, os, re, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PACK = os.path.join(ROOT, "pack", "overrides", "server", "world", "datapacks", "stillwild_fixes", "pack.mcmeta")

# ---- rules: items nothing may craft (shell-style patterns) ----
REMOVED = {
    "toms_storage": [
        "wireless_terminal", "adv_wireless_terminal",
    ],
}


def results(node):
    """Every item id a recipe can produce."""
    found = []
    if isinstance(node, dict):
        for key in ("result", "results"):
            value = node.get(key)
            for entry in value if isinstance(value, list) else [value]:
                if isinstance(entry, dict) and isinstance(entry.get("id"), str):
                    found.append(entry["id"])
                elif isinstance(entry, str):
                    found.append(entry)
    return found


def main():
    hidden = {}   # namespace -> sorted list of paths inside data/<namespace>/
    removed_items = set()
    for jar in sorted(glob.glob(os.path.join(ROOT, "dist", "server", "mods", "*.jar"))):
        with zipfile.ZipFile(jar) as z:
            names = z.namelist()
            recipes = {}
            for n in names:
                m = re.match(r"data/([^/]+)/recipe/(.+)\.json$", n)
                if not m or m.group(1) not in REMOVED:
                    continue
                try:
                    made = results(json.loads(z.read(n)))
                except ValueError:
                    continue
                for item in made:
                    ns, _, path = item.partition(":")
                    if ns in REMOVED and any(fnmatch.fnmatch(path, p) for p in REMOVED[ns]):
                        recipes[f"{m.group(1)}:{m.group(2)}"] = n
                        removed_items.add(item)
            if not recipes:
                continue
            for n in recipes.values():
                ns, path = n.split("/", 2)[1:]
                hidden.setdefault(ns, set()).add(path)
            for n in names:  # advancements that only exist to unlock one of those recipes
                m = re.match(r"data/([^/]+)/advancement/(.+)\.json$", n)
                if not m:
                    continue
                try:
                    unlocks = json.loads(z.read(n)).get("rewards", {}).get("recipes", [])
                except ValueError:
                    continue
                if unlocks and all(r in recipes for r in unlocks):
                    hidden.setdefault(m.group(1), set()).add(f"advancement/{m.group(2)}.json")

    with open(PACK, encoding="utf-8") as f:
        meta = json.load(f)
    meta["filter"] = {"block": [{"namespace": "^" + re.escape(ns) + "$", "path": "^" + re.escape(p) + "$"}
                                for ns in sorted(hidden) for p in sorted(hidden[ns])]}
    with open(PACK, "w", encoding="utf-8", newline="\n") as f:
        json.dump(meta, f, indent=2)
        f.write("\n")
    for ns in sorted(hidden):
        n_recipes = sum(p.startswith("recipe/") for p in hidden[ns])
        print(f"{ns}: {n_recipes} recipes and {len(hidden[ns]) - n_recipes} advancements hidden")
    listed = {f"{ns}:{p}" for ns, ps in REMOVED.items() for p in ps if "*" not in p}
    missing = sorted(listed - removed_items)
    if missing:
        print("no recipe found for (already uncraftable, or renamed):", ", ".join(missing))
    print(len(removed_items), "items can no longer be crafted")


if __name__ == "__main__":
    main()
