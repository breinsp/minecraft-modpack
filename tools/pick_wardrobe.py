"""Choose which of MCA Reborn's villager outfits fit the pack, and write the choice into the
stillwild_fixes data pack (pack/overrides/server/world/datapacks/stillwild_fixes).

MCA ships about 320 outfits. Many are fine for a quiet northern world; others are plain neon shirts,
striped pink tops and the like. MCA reads its outfit lists from data (data/mca/skins/clothing/*.json),
so a world data pack can replace them. This script looks at every outfit's texture, measures how much
of it is in loud colours, and writes lists without the loud ones.

  python tools/pick_wardrobe.py            writes the three lists and prints what was dropped
  python tools/pick_wardrobe.py --sheet    also writes dist/wardrobe-dropped.png and dist/wardrobe-kept.png

The result is committed, so the normal build does not need this script. Run it again after an MCA
update. It needs Pillow (pip install pillow) and the MCA jar from a finished build in dist/server/mods.
"""
import colorsys, glob, io, json, os, sys, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "pack", "overrides", "server", "world", "datapacks", "stillwild_fixes", "data", "mca", "skins", "clothing")

# ---- rules ----
LOUD_SHARE = 0.10     # an outfit is dropped when more than this share of it is in loud colours
KEEP_AT_LEAST = 2     # ... but every group (men, women or either, per profession or age) keeps this many


def loud(r, g, b):
    """A strong, bright colour that is not a brown, tan or ochre."""
    h, s, v = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)
    hue = h * 360
    if 285 <= hue <= 350 and s > 0.2 and v > 0.7:
        return True                      # pink and magenta, pastel ones included
    if s > 0.4 and v > 0.85 and not 15 <= hue <= 50:
        return True                      # light but vivid: lime, candy yellow, sky-blue plastic
    if s <= 0.5 or v <= 0.6:
        return False
    earth = 15 <= hue <= 50 and v < 0.85
    return not earth


def loud_share(image):
    pixels = [p for p in image.convert("RGBA").get_flattened_data() if p[3] > 200]
    return sum(loud(r, g, b) for r, g, b, _ in pixels) / len(pixels) if pixels else 0.0


def main():
    from PIL import Image
    jars = glob.glob(os.path.join(ROOT, "dist", "server", "mods", "mca-fabric-*.jar"))
    if not jars:
        raise SystemExit("MCA Reborn is not in dist/server/mods: run python tools/build_pack.py build first")
    jar = zipfile.ZipFile(jars[0])
    os.makedirs(OUT, exist_ok=True)
    dropped_all, kept_all = [], []
    for group in ("male", "female", "neutral"):
        entries = json.loads(jar.read(f"data/mca/skins/clothing/{group}.json"))
        scored = []
        for e in entries:
            image = Image.open(io.BytesIO(jar.read("assets/" + e["id"].replace(":", "/", 1))))
            scored.append((loud_share(image), e, image.copy()))
        keep = [s for s in scored if s[0] <= LOUD_SHARE]
        for profession in sorted({e["profession"] for _, e, _ in scored}):
            have = [s for s in keep if s[1]["profession"] == profession]
            spare = sorted((s for s in scored if s[1]["profession"] == profession and s not in keep), key=lambda s: s[0])
            keep += spare[:max(0, KEEP_AT_LEAST - len(have))]
        kept_ids = {id(s) for s in keep}
        kept = [s for s in scored if id(s) in kept_ids]          # original order
        dropped = [s for s in scored if id(s) not in kept_ids]
        with open(os.path.join(OUT, group + ".json"), "w", encoding="utf-8", newline="\n") as f:
            json.dump([e for _, e, _ in kept], f, indent=1)
            f.write("\n")
        print(f"{group}: kept {len(kept)} of {len(scored)}")
        for share, e, _ in sorted(dropped, key=lambda s: -s[0]):
            print(f"   dropped {e['id'].split('clothing/')[1]:42} {share:.0%} loud")
        dropped_all += dropped
        kept_all += kept
    if "--sheet" in sys.argv:
        for name, rows in (("dropped", dropped_all), ("kept", kept_all)):
            rows = sorted(rows, key=lambda s: -s[0])
            cols, cell = 14, 68
            sheet = Image.new("RGB", (cols * cell, ((len(rows) + cols - 1) // cols) * cell), (40, 40, 40))
            for i, (_, _, image) in enumerate(rows):
                tile = Image.new("RGBA", (64, 64), (90, 90, 90, 255))
                tile.alpha_composite(image.convert("RGBA").resize((64, 64), Image.NEAREST))
                sheet.paste(tile.convert("RGB"), ((i % cols) * cell + 2, (i // cols) * cell + 2))
            path = os.path.join(ROOT, "dist", f"wardrobe-{name}.png")
            sheet.save(path)
            print("wrote", path)


if __name__ == "__main__":
    main()
