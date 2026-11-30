"""Convert the Still Life 0.3 data pack (Minecraft 1.21.5-1.21.8 format) to the 26.2 format.
Private test only: Still Life is all-rights-reserved, the output must not be published.

Usage: port_still_life.py <still_life_src> <out_dir> <lithosphere_unpacked> <vanilla_26.2_data_root>
"""
import sys, json, os, shutil, glob

src, out, litho, vanilla = sys.argv[1:5]
report = []


def load(p):
    with open(p, encoding="utf-8") as f:
        return json.load(f)


def save(p, obj):
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8") as f:
        json.dump(obj, f, indent=2)


def hexcol(v):
    return v if isinstance(v, str) else "#%06x" % (v & 0xFFFFFF)


DEFAULT_MOOD = {"block_search_extent": 8, "offset": 2.0, "sound": "minecraft:ambient.cave", "tick_delay": 6000}


def convert_biome(b):
    """effects -> effects + attributes, following how vanilla's own biomes changed."""
    old = b.get("effects", {})
    eff, attr = {}, dict(b.get("attributes", {}))
    for k in ("water_color", "grass_color", "foliage_color", "dry_foliage_color"):
        if k in old:
            eff[k] = hexcol(old[k])
    if "grass_color_modifier" in old:
        eff["grass_color_modifier"] = old["grass_color_modifier"]
    for k in ("sky_color", "fog_color", "water_fog_color"):
        if k in old:
            attr["minecraft:visual/" + k] = hexcol(old[k])
    music = old.get("music")
    if music:
        d = music[0]["data"]
        attr["minecraft:audio/background_music"] = {
            "default": {"max_delay": d["max_delay"], "min_delay": d["min_delay"], "sound": d["sound"]}}
    if old.get("music_volume", 1.0) != 1.0:
        attr["minecraft:audio/music_volume"] = old["music_volume"]
    ambient = {}
    if old.get("mood_sound") and old["mood_sound"] != DEFAULT_MOOD:
        ambient["mood"] = old["mood_sound"]
    if "ambient_sound" in old:
        ambient["loop"] = old["ambient_sound"]
    if "additions_sound" in old:
        ambient["additions"] = old["additions_sound"]
    if ambient:
        attr["minecraft:audio/ambient_sounds"] = ambient
    if "particle" in old:
        attr["minecraft:visual/ambient_particles"] = [
            {"particle": old["particle"]["options"], "probability": old["particle"]["probability"]}]
    handled = {"water_color", "grass_color", "foliage_color", "dry_foliage_color", "grass_color_modifier", "sky_color",
               "fog_color", "water_fog_color", "music", "music_volume", "mood_sound", "ambient_sound",
               "additions_sound", "particle"}
    left = set(old) - handled
    if left:
        report.append(f"biome effects not handled: {sorted(left)}")
    b["effects"] = eff
    if attr:
        b["attributes"] = attr
    return b


if os.path.exists(out):
    shutil.rmtree(out)
shutil.copytree(src, out)

# pack metadata: data pack format 107.1 is Minecraft 26.2
save(os.path.join(out, "pack.mcmeta"), {"pack": {
    "description": "Still Life 0.3 by Jayzet - private 26.2 test port",
    "min_format": [107, 0], "max_format": 107}})

# biomes
n = 0
for f in glob.glob(os.path.join(out, "data", "*", "worldgen", "biome", "**", "*.json"), recursive=True):
    save(f, convert_biome(load(f)))
    n += 1
report.append(f"biomes converted: {n}")

# noise settings: Lithosphere's 26.2 version, with Still Life's climate functions, spawn target and surface rule
ns = os.path.join(out, "data", "minecraft", "worldgen", "noise_settings")
sl = load(os.path.join(ns, "overworld.json"))
base = load(os.path.join(litho, "overlay_26.2", "data", "minecraft", "worldgen", "noise_settings", "overworld.json"))
for key in ("temperature", "vegetation"):
    base["noise_router"][key] = sl["noise_router"][key]
base["spawn_target"] = sl["spawn_target"]
base["surface_rule"] = sl["surface_rule"]
save(os.path.join(ns, "overworld.json"), base)
old_ns = os.path.join(ns, "overworld_old.json")
if os.path.exists(old_ns):
    os.remove(old_ns)
    report.append("removed unused noise_settings/overworld_old.json")

# features: trees and rule-based block providers changed shape (random_patch is restored by the helper mod)
NOT_PROTECTED = {"type": "minecraft:not", "predicate": {
    "type": "minecraft:matching_block_tag", "tag": "minecraft:cannot_replace_below_tree_trunk"}}
counts = {"trees": 0, "rule providers": 0}


def fix_features(o):
    if isinstance(o, list):
        for v in o:
            fix_features(v)
        return
    if not isinstance(o, dict):
        return
    for v in o.values():
        fix_features(v)
    if o.get("type") == "minecraft:tree" and isinstance(o.get("config"), dict) and "dirt_provider" in o["config"]:
        c = o["config"]
        provider, force = c.pop("dirt_provider"), c.pop("force_dirt", False)
        # same shape vanilla's own trees got: put the block under the trunk unless that spot is protected
        condition = {"type": "minecraft:true"} if force else NOT_PROTECTED
        c["below_trunk_provider"] = {"type": "minecraft:rule_based_state_provider",
                                     "rules": [{"if_true": condition, "then": provider}]}
        counts["trees"] += 1
    if "rules" in o and "fallback" in o and "type" not in o:
        o["type"] = "minecraft:rule_based_state_provider"
        counts["rule providers"] += 1
    # alter_ground used to touch only grass and dirt; in 26.x the provider itself must carry that
    # condition, otherwise it places its block anywhere (trees then stack on each other's canopies)
    if o.get("type") == "minecraft:alter_ground" and isinstance(o.get("provider"), dict)             and o["provider"].get("type") != "minecraft:rule_based_state_provider":
        o["provider"] = {"type": "minecraft:rule_based_state_provider", "rules": [{
            "if_true": {"type": "minecraft:matching_block_tag", "tag": "minecraft:beneath_tree_podzol_replaceable"},
            "then": o["provider"]}]}
        counts["alter_ground"] = counts.get("alter_ground", 0) + 1
    # giant mushrooms now say what they may stand on; use vanilla's own tags
    if o.get("type") in ("minecraft:huge_brown_mushroom", "minecraft:huge_red_mushroom") and isinstance(o.get("config"), dict):
        name = o["type"].split(":")[1]
        o["config"].setdefault("can_place_on", {"type": "minecraft:matching_block_tag",
                                                "tag": f"minecraft:{name}_can_place_on"})
        counts["mushrooms"] = counts.get("mushrooms", 0) + 1
    # number providers no longer accept the old {"type": ..., "value": {...}} wrapper
    if isinstance(o.get("type"), str) and isinstance(o.get("value"), dict) and set(o) == {"type", "value"}:
        o.update(o.pop("value"))
        counts["number providers"] = counts.get("number providers", 0) + 1
    # the chain block was renamed to iron_chain in 1.21.9
    for k, v in o.items():
        if v == "minecraft:chain":
            o[k] = "minecraft:iron_chain"
            counts["chain renames"] = counts.get("chain renames", 0) + 1


for kind in ("configured_feature", "placed_feature"):
    for f in glob.glob(os.path.join(out, "data", "*", "worldgen", kind, "**", "*.json"), recursive=True):
        j = load(f)
        fix_features(j)
        save(f, j)
report.append(f"features fixed: {counts}")


# surface rule names a biome that does not exist (typo "momsoon_forest"); older versions ignored it
def drop_unknown_biomes(o):
    if isinstance(o, list):
        for v in o:
            drop_unknown_biomes(v)
    elif isinstance(o, dict):
        if o.get("type") == "minecraft:biome" and isinstance(o.get("biome_is"), list):
            before = len(o["biome_is"])
            o["biome_is"] = [b for b in o["biome_is"] if b != "still_life:momsoon_forest"]
            if len(o["biome_is"]) != before:
                report.append("surface rule: dropped reference to missing biome still_life:momsoon_forest")
        for v in o.values():
            drop_unknown_biomes(v)


ns_file = os.path.join(ns, "overworld.json")
j = load(ns_file)
drop_unknown_biomes(j["surface_rule"])
save(ns_file, j)

# wolf variants need baby textures since 26.1
for f in glob.glob(os.path.join(out, "data", "minecraft", "wolf_variant", "*.json")):
    w, v = load(f), load(os.path.join(vanilla, "data", "minecraft", "wolf_variant", os.path.basename(f)))
    w.setdefault("baby_assets", v["baby_assets"])
    save(f, w)

print("\n".join(report))
