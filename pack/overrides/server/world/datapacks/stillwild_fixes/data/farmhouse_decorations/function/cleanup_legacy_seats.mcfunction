# Farmhouse Decorations 26.9 ships this function with a selector that does not parse on 26.2
# (tag=farmhouse_decorations:seat). A function that fails to load breaks the shared minecraft:load
# tag, so the load functions of Dungeons and Taverns and Structory Towers stop running too.
# It only removes seat entities left by older versions of the mod; a new world has none.
