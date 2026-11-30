"""Convert the Still Life 0.3 data pack (Minecraft 1.21.5-1.21.8 format) to the 26.2 format.
Private test only: Still Life is all-rights-reserved, the output must not be published.

Usage: port_still_life.py <still_life_src> <out_dir> <lithosphere_unpacked>
"""
import sys, json, os, shutil, glob

src, out, litho = sys.argv[1:4]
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

# wolf variants need baby textures since 26.1; vanilla names them like the adult ones plus "_baby"
for f in glob.glob(os.path.join(out, "data", "minecraft", "wolf_variant", "*.json")):
    w = load(f)
    w.setdefault("baby_assets", {k: v + "_baby" for k, v in w["assets"].items()})
    save(f, w)

# Still Life 0.3 leaves about 70 of its biomes without any habitat tag, and creature mods place
# their animals by those tags (Naturalist: deer and bears in #c:is_forest, sparrows in #c:is_plains).
# Those biomes held nothing but vanilla animals. Only the c: tags are extended: the minecraft: ones
# also steer vanilla mechanics and structures and stay as Still Life ships them.
HABITATS = {
    "is_forest": """aspen_parkland aspen_woodlands buried_woods coastal_temperate_rainforest
        old_growth_coastal_temperate_rainforest sparse_temperate_rainforest temperate_rainforest
        temperate_rainforest_highlands temperate_rainforest_wetlands coniferous_woodlands
        humid_subtropical_woodlands mixed_wood_forest spruce_fir_forest pinelands wooded_prairie""",
    "is_taiga": """aspen_taiga scorched_taiga snowy_taiga snowy_taiga_clearings frozen_taiga
        frozen_taiga_clearings taiga_shield wooded_boreal_fields wooded_tundra""",
    "is_plains": """aspen_parkland aspen_prairie prairie prairie_highlands prairie_lowlands lush_prairie
        semiarid_prairie wooded_prairie flooded_prairie marl_prairie dry_cold_steppe cold_semi_desert
        mediterranean_steppe shrub_steppe wooded_mediterranean_steppe mixed_wood_plains montane_meadows
        blooming_montane_meadows boreal_fields lush_tundra warm_shrubland dry_warm_shrubland
        mediterranean_shrubland""",
    "is_swamp": """aspen_swamp bayou floodplain flooded_prairie marl_prairie
        flooded_tropical_deciduous_rainforest muskeg frozen_muskeg snowy_muskeg
        temperate_rainforest_wetlands""",
    "is_savanna": "cacti_savanna tropical_thorn_clearings tropical_thorn_forest tropical_scrubland humid_savanna",
    "is_jungle": """tropical_broadleaf_forest tropical_deciduous_rainforest
        old_growth_tropical_deciduous_rainforest flooded_tropical_deciduous_rainforest""",
    "is_desert": "blooming_desert cold_desert painted_arid_desert painted_basin painted_xeric_shrubland salt_lake yucca_scrubland",
    "is_badlands": "painted_arid_desert painted_basin painted_peaks painted_xeric_shrubland snowy_painted_peaks",
    "is_beach": "arctic_snowy_beach snowy_beach dry_temperate_beach humid_temperate_beach warm_temperate_beach subtropical_beach",
    "is_snowy": """frozen_taiga frozen_taiga_clearings frozen_tundra snowy_taiga snowy_taiga_clearings
        snowy_muskeg frozen_muskeg arctic_snowy_beach snowy_beach snowy_painted_peaks""",
    "is_mountain": "painted_peaks snowy_painted_peaks prairie_highlands temperate_rainforest_highlands",
    "is_cave": "mossy_caves",
    "is_underground": "mossy_caves",
}
# Naturalist animals whose own tags name vanilla biomes or minecraft: tags only.
NATURALIST = {
    "boar": ["#c:is_forest"],
    "hedgehog": ["#c:is_forest", "#c:is_plains"],
    "turkey": ["#c:is_forest", "#c:is_taiga"],
    "duck": ["#c:is_river"],
    "ostrich": ["#c:is_savanna"],
    "ant_hill": ["#c:is_jungle", "#c:is_savanna"],
    "jungle_scorpion": ["#c:is_jungle"],
    "capybara": ["#c:is_jungle"],
    "desert_scorpion": ["#c:is_desert", "#c:is_badlands"],
    "komodo_dragon": ["#c:is_desert", "#c:is_badlands"],
    "mammoth": ["#c:is_snowy", "#c:is_icy"],
    "great_white_shark": ["still_life:tropical_shallow_ocean", "still_life:tropical_deep_ocean",
                          "still_life:subtropical_shallow_ocean", "still_life:subtropical_deep_ocean"],
}


def extend_tag(namespace, name, values):
    path = os.path.join(out, "data", namespace, "tags", "worldgen", "biome", name + ".json")
    tag = load(path) if os.path.exists(path) else {"values": []}
    have = {v if isinstance(v, str) else v["id"] for v in tag["values"]}
    new = [v for v in values if v not in have]
    tag["values"] += new
    save(path, tag)
    return len(new)


# a tag that names a missing biome or tag fails to load as a whole, so check every name first
biome_dir = os.path.join(out, "data", "still_life", "worldgen", "biome")
added = 0
for name, biomes in HABITATS.items():
    biomes = biomes.split()
    missing = [b for b in biomes if not os.path.exists(os.path.join(biome_dir, b + ".json"))]
    if missing:
        raise SystemExit(f"habitat tag {name} names biomes Still Life does not have: {missing}")
    added += extend_tag("c", name, ["still_life:" + b for b in biomes])
for animal, values in NATURALIST.items():
    for v in values:
        ref = os.path.join(out, "data", "c", "tags", "worldgen", "biome", v[3:] + ".json") if v.startswith("#c:") \
            else os.path.join(biome_dir, v.split(":")[1] + ".json")
        if not os.path.exists(ref):
            raise SystemExit(f"Naturalist tag has_{animal} names something that does not exist: {v}")
    added += extend_tag("naturalist", "has_" + animal, values)
report.append(f"habitat tags: {added} entries added so that creature mods find the Still Life biomes")

print(chr(10).join(report))
