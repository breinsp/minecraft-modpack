"""Produce the Still Life data pack for the server's world, converted to Minecraft 26.2.

Downloads Still Life 0.3 and Lithosphere 1.8.2 from Modrinth (hash-checked), converts Still Life
with tools/port_still_life.py and writes the result to dist/server/world/datapacks/still_life.
The data pack has to be there BEFORE the server creates the world.

Still Life is all-rights-reserved. This runs on your own machine for your own server; do not
publish or pass on the converted pack.

  python tools/make_still_life_port.py
"""
import hashlib, json, os, shutil, subprocess, sys, urllib.parse, urllib.request, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE = os.path.join(ROOT, ".cache")
API = "https://api.modrinth.com/v2"
UA = "modpack-build-script/1.0"
STILL_LIFE_VERSION = "0.3"


def get_json(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=60) as r:
        return json.load(r)


def modrinth_file(slug, version_number, loader):
    q = urllib.parse.urlencode({"loaders": json.dumps([loader])})
    v = next(v for v in get_json(f"{API}/project/{slug}/version?{q}") if v["version_number"] == version_number)
    f = next((x for x in v["files"] if x["primary"]), v["files"][0])
    dest = os.path.join(CACHE, "still-life-port", f"{slug}-{version_number}".replace("+", "_") + os.path.splitext(f["filename"])[1])
    if not os.path.exists(dest):
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        subprocess.run(["curl", "-sSfL", "-A", UA, "-o", dest, f["url"]], check=True)
    with open(dest, "rb") as fh:
        if hashlib.sha512(fh.read()).hexdigest() != f["hashes"]["sha512"]:
            os.remove(dest)
            raise SystemExit(f"hash mismatch for {slug} {version_number}")
    return dest


def unpack(archive, name):
    out = os.path.join(CACHE, "still-life-port", name)
    shutil.rmtree(out, ignore_errors=True)
    with zipfile.ZipFile(archive) as z:
        z.extractall(out)
    return out


def main():
    with open(os.path.join(ROOT, "pack", "lock.json"), encoding="utf-8") as f:
        litho_version = json.load(f)["files"]["lithosphere"]["version"]
    still_life = unpack(modrinth_file("still-life", STILL_LIFE_VERSION, "datapack"), "still-life-src")
    lithosphere = unpack(modrinth_file("lithosphere", litho_version, "fabric"), "lithosphere-src")
    out = os.path.join(ROOT, "dist", "server", "world", "datapacks", "still_life")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    subprocess.run([sys.executable, os.path.join(ROOT, "tools", "port_still_life.py"), still_life, out, lithosphere], check=True)
    print("written", out)


if __name__ == "__main__":
    main()
