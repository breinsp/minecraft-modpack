"""Resolve and build the modpack.

  python tools/build_pack.py resolve   pack/manifest.toml -> pack/lock.json (versions, hashes, URLs)
  python tools/build_pack.py build     pack/lock.json     -> dist/<name>-<version>-client.mrpack
                                                             dist/server/ (mods folder, launcher, scripts)
  python tools/build_pack.py client    pack/lock.json     -> dist/client/ (a plain game folder for
                                                             launchers that cannot import .mrpack)

Only Modrinth is used. Nothing downloaded is committed; dist/ and .cache/ are git-ignored.
"""
import hashlib, json, os, shutil, subprocess, sys, tomllib, urllib.parse, urllib.request, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
API = "https://api.modrinth.com/v2"
UA = "modpack-build-script/1.0"
CACHE = os.path.join(ROOT, ".cache", "downloads")
LOCK = os.path.join(ROOT, "pack", "lock.json")
KIND_LOADER = {"mod": "fabric", "resourcepack": "minecraft", "shader": "iris"}
KIND_DIR = {"mod": "mods", "resourcepack": "resourcepacks", "shader": "shaderpacks"}
# Our own mods (mods/<name>, built by tools/build_<name>.py into mods/<name>/build/<name>.jar).
OWN_SERVER_MODS = ("zshim", "questgivers")  # server only
OWN_BOTH_MODS = ("smalllogs",)  # client and server: blocks the client must know


def own_jar(name):
    path = os.path.join(ROOT, "mods", name, "build", name + ".jar")
    if not os.path.exists(path):
        print(f"WARNING: {name} is not built yet (python tools/build_{name}.py); the pack is incomplete")
        return None
    return path


def get_json(url):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=60) as r:
        return json.load(r)


def manifest():
    with open(os.path.join(ROOT, "pack", "manifest.toml"), "rb") as f:
        return tomllib.load(f)


def merge_side(a, b):
    return a if a == b else "both"


def pick_version(slug, kind, mc, pin):
    q = urllib.parse.urlencode({"loaders": json.dumps([KIND_LOADER[kind]]), "game_versions": json.dumps([mc])})
    versions = get_json(f"{API}/project/{slug}/version?{q}")
    if pin:
        versions = [v for v in versions if v["version_number"] == pin]
    if not versions:
        return None
    releases = [v for v in versions if v["version_type"] == "release"]
    return (releases or versions)[0]


def resolve():
    m = manifest()
    mc, pins = m["pack"]["minecraft"], m.get("pins", {})
    wanted = []  # (slug, kind, side, role)
    for side in ("both", "server", "client"):
        wanted += [(s, "mod", side, "listed") for s in m["mods"].get(side, [])]
    wanted += [(s, "resourcepack", "client", "enabled") for s in m["resourcepacks"].get("enabled", [])]
    wanted += [(s, "resourcepack", "client", "available") for s in m["resourcepacks"].get("available", [])]
    wanted += [(m["shaders"]["default"], "shader", "client", "default")]
    wanted += [(s, "shader", "client", "available") for s in m["shaders"].get("available", [])]

    entries, missing, queue, slug_of = {}, [], list(wanted), {}
    while queue:
        slug, kind, side, role = queue.pop(0)
        if slug in entries:
            e = entries[slug]
            if e["side"] != merge_side(e["side"], side):
                e["side"] = merge_side(e["side"], side)
                # a dependency that is now needed on more sides: its own dependencies follow
                queue += [(d, "mod", e["side"], "dependency") for d in e["requires"]]
            continue
        v = pick_version(slug, kind, mc, pins.get(slug))
        if v is None:
            missing.append((slug, role))
            continue
        f = next((x for x in v["files"] if x["primary"]), v["files"][0])
        requires = []
        for d in v["dependencies"]:
            if d["dependency_type"] == "required" and d.get("project_id") and kind == "mod":
                pid = d["project_id"]
                if pid not in slug_of:
                    slug_of[pid] = get_json(f"{API}/project/{pid}")["slug"]
                requires.append(slug_of[pid])
        entries[slug] = {"kind": kind, "side": side, "role": role, "version": v["version_number"],
                         "type": v["version_type"], "published": v["date_published"][:10],
                         "filename": f["filename"], "url": f["url"], "size": f["size"],
                         "sha1": f["hashes"]["sha1"], "sha512": f["hashes"]["sha512"], "requires": requires}
        print(f"  {slug:34} {v['version_number']:30} {side:7} {role}")
        queue += [(d, "mod", side, "dependency") for d in requires]
    lock = {"pack": m["pack"], "files": dict(sorted(entries.items()))}
    with open(LOCK, "w", encoding="utf-8", newline="\n") as f:
        json.dump(lock, f, indent=1)
        f.write("\n")
    print(f"\n{len(entries)} files locked -> pack/lock.json")
    if missing:
        print("NOT AVAILABLE for", mc, "(left out):", ", ".join(f"{s} [{r}]" for s, r in missing))
    return 1 if any(r != "dependency" for _, r in missing) else 0


def fetch(entry):
    os.makedirs(CACHE, exist_ok=True)
    path = os.path.join(CACHE, entry["sha1"] + "-" + entry["filename"])
    if not os.path.exists(path):
        subprocess.run(["curl", "-sSfL", "-A", UA, "-o", path, entry["url"]], check=True)
    with open(path, "rb") as f:
        if hashlib.sha512(f.read()).hexdigest() != entry["sha512"]:
            os.remove(path)
            raise SystemExit(f"hash mismatch for {entry['filename']}")
    return path


def build():
    with open(LOCK, encoding="utf-8") as f:
        lock = json.load(f)
    pack, files = lock["pack"], lock["files"]
    dist = os.path.join(ROOT, "dist")
    os.makedirs(dist, exist_ok=True)

    # ----- client pack (.mrpack: an index of downloads plus an overrides folder) -----
    index_files = []
    for slug, e in files.items():
        if e["side"] == "server":
            continue
        index_files.append({
            "path": f"{KIND_DIR[e['kind']]}/{e['filename']}",
            "hashes": {"sha1": e["sha1"], "sha512": e["sha512"]},
            "env": {"client": "required", "server": "required" if e["side"] == "both" else "unsupported"},
            "downloads": [e["url"]], "fileSize": e["size"]})
    index = {"formatVersion": 1, "game": "minecraft", "versionId": pack["version"], "name": pack["name"],
             "summary": pack["summary"], "files": index_files,
             "dependencies": {"minecraft": pack["minecraft"], "fabric-loader": pack["fabric_loader"]}}
    enabled = [e for e in files.values() if e["kind"] == "resourcepack" and e["role"] == "enabled"]
    shader = next(e for e in files.values() if e["kind"] == "shader" and e["role"] == "default")
    packs = ["vanilla", "fabric"] + [f"file/{e['filename']}" for e in enabled]
    generated = {
        "overrides/options.txt": "resourcePacks:" + json.dumps(packs, separators=(",", ":")) + "\n",
        "overrides/config/iris.properties": f"shaderPack={shader['filename']}\nenableShaders=true\n",
    }
    mrpack = os.path.join(dist, f"{pack['name']}-{pack['version']}-client.mrpack")
    with zipfile.ZipFile(mrpack, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("modrinth.index.json", json.dumps(index, indent=1))
        for name, text in generated.items():
            z.writestr(name, text)
        src = os.path.join(ROOT, "pack", "overrides", "client")
        for dp, _, fn in os.walk(src):
            for n in fn:
                full = os.path.join(dp, n)
                z.write(full, "overrides/" + os.path.relpath(full, src).replace("\\", "/"))
        for name in OWN_BOTH_MODS:
            if own_jar(name):
                z.write(own_jar(name), f"overrides/mods/{name}.jar")
    print(f"client pack: {mrpack} ({len(index_files)} files)")

    # ----- server set (real files, ready to copy to the host) -----
    server = os.path.join(dist, "server")
    mods = os.path.join(server, "mods")
    if os.path.isdir(mods):
        shutil.rmtree(mods)
    os.makedirs(mods)
    later_slugs = set(manifest().get("server", {}).get("add_after_world_creation", []))
    later = os.path.join(server, "add-after-world-creation")
    shutil.rmtree(later, ignore_errors=True)
    count = 0
    for slug, e in files.items():
        if e["kind"] == "mod" and e["side"] in ("both", "server"):
            target = later if slug in later_slugs else mods
            os.makedirs(target, exist_ok=True)
            shutil.copy(fetch(e), os.path.join(target, e["filename"]))
            count += 1
    src = os.path.join(ROOT, "pack", "overrides", "server")
    for dp, _, fn in os.walk(src):
        for n in fn:
            full = os.path.join(dp, n)
            dest = os.path.join(server, os.path.relpath(full, src))
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            shutil.copy(full, dest)
    for name in OWN_SERVER_MODS + OWN_BOTH_MODS:
        if own_jar(name):
            shutil.copy(own_jar(name), os.path.join(mods, name + ".jar"))
            count += 1
    launcher = os.path.join(server, "fabric-server-launch.jar")
    if not os.path.exists(launcher):
        installer = get_json("https://meta.fabricmc.net/v2/versions/installer")[0]["version"]
        url = (f"https://meta.fabricmc.net/v2/versions/loader/{pack['minecraft']}/"
               f"{pack['fabric_loader']}/{installer}/server/jar")
        subprocess.run(["curl", "-sSfL", "-A", UA, "-o", launcher, url], check=True)
    print(f"server set: {server} ({count} mods)")
    # trade and loot balance, worked out from the mods that were just put in place
    subprocess.run([sys.executable, os.path.join(ROOT, "tools", "build_balance_pack.py")], check=True)
    return 0


def client():
    """A plain game folder for launchers that cannot import .mrpack (for example the official one).
    Point a Fabric profile's game directory at dist/client. Saves and settings in it are kept."""
    with open(LOCK, encoding="utf-8") as f:
        lock = json.load(f)
    files = lock["files"]
    out = os.path.join(ROOT, "dist", "client")
    for d in set(KIND_DIR.values()):
        os.makedirs(os.path.join(out, d), exist_ok=True)
    wanted = {}
    for e in files.values():
        if e["side"] != "server":
            wanted[os.path.join(KIND_DIR[e["kind"]], e["filename"])] = e
    # drop files of ours that are no longer in the lock (only the jars and zips in managed folders)
    for d in set(KIND_DIR.values()):
        for n in os.listdir(os.path.join(out, d)):
            # debugbridge.jar is the local development helper (tools/build_debugbridge.py); leave it alone
            ours = n == "debugbridge.jar" or n in {m + ".jar" for m in OWN_BOTH_MODS}
            if os.path.join(d, n) not in wanted and n.endswith((".jar", ".zip")) and not ours:
                os.remove(os.path.join(out, d, n))
    for rel, e in wanted.items():
        dest = os.path.join(out, rel)
        if not os.path.exists(dest) or os.path.getsize(dest) != e["size"]:
            shutil.copy(fetch(e), dest)
    for name in OWN_BOTH_MODS:
        if own_jar(name):
            shutil.copy(own_jar(name), os.path.join(out, "mods", name + ".jar"))
    enabled = [e for e in files.values() if e["kind"] == "resourcepack" and e["role"] == "enabled"]
    shader = next(e for e in files.values() if e["kind"] == "shader" and e["role"] == "default")
    packs = ["vanilla", "fabric"] + [f"file/{e['filename']}" for e in enabled]
    defaults = {
        "options.txt": ["resourcePacks:" + json.dumps(packs, separators=(",", ":"))],
        os.path.join("config", "iris.properties"): [f"shaderPack={shader['filename']}", "enableShaders=true"],
    }
    # the pack's own client settings (pack/overrides/client), the same files the .mrpack carries
    src = os.path.join(ROOT, "pack", "overrides", "client")
    for dp, _, fn in os.walk(src):
        for n in fn:
            full = os.path.join(dp, n)
            dest = os.path.join(out, os.path.relpath(full, src))
            if not os.path.exists(dest):  # only on first build: never overwrite the player's settings
                os.makedirs(os.path.dirname(dest), exist_ok=True)
                shutil.copy(full, dest)
    for rel, lines in defaults.items():  # only on first build: never overwrite the player's settings
        dest = os.path.join(out, rel)
        if not os.path.exists(dest):
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            with open(dest, "w", encoding="utf-8", newline="\n") as f:
                f.write("\n".join(lines) + "\n")
    print(f"client folder: {out} ({len(wanted)} files)")
    return 0


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else ""
    sys.exit({"resolve": resolve, "build": build, "client": client}.get(cmd, lambda: print(__doc__) or 2)())
