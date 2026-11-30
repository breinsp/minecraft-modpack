"""Download test inputs. Each download lands in its own directory under spike/dl/.
Usage: fetch.py <spike_dir> <mc_version>
"""
import sys, json, os, urllib.request, urllib.parse, hashlib, subprocess

UA = {"User-Agent": "modpack-research-script/1.0"}
API = "https://api.modrinth.com/v2"


def get_json(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60) as r:
        return json.load(r)


def download(url, dest):
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        return "cached"
    # curl, because Python's certificate store on this machine cannot verify the download CDN
    subprocess.run(["curl", "-sSfL", "-A", UA["User-Agent"], "-o", dest, url], check=True)
    return "downloaded"


def modrinth(spike, slug, mc, loader, label=None, any_mc=False, version_number=None):
    q = {"loaders": json.dumps([loader])}
    if not any_mc:
        q["game_versions"] = json.dumps([mc])
    vs = get_json(f"{API}/project/{slug}/version?" + urllib.parse.urlencode(q))
    if version_number:
        vs = [v for v in vs if v["version_number"] == version_number]
    if not vs:
        print(f"!! {slug}: no {loader} build for {mc}")
        return None
    v = vs[0]
    f = next((x for x in v["files"] if x["primary"]), v["files"][0])
    dest = os.path.join(spike, "dl", label or f"{slug}-{mc}", f["filename"])
    st = download(f["url"], dest)
    sha = hashlib.sha512(open(dest, "rb").read()).hexdigest()
    ok = "sha-ok" if sha == f["hashes"]["sha512"] else "SHA-MISMATCH"
    print(f"{slug:26} {v['version_number']:28} {v['game_versions'][-3:]} {st} {ok} -> {dest}")
    return dest


if __name__ == "__main__":
    spike, mc = sys.argv[1], sys.argv[2]
    for slug in ["fabric-api", "lithostitched", "lithosphere", "more-density-functions", "chunky", "c2me-fabric"]:
        modrinth(spike, slug, mc, "fabric")
    modrinth(spike, "still-life", mc, "datapack", label="still-life-datapack", any_mc=True, version_number="0.3")
    loader = get_json(f"https://meta.fabricmc.net/v2/versions/loader/{mc}")[0]["loader"]["version"]
    installer = get_json("https://meta.fabricmc.net/v2/versions/installer")[0]["version"]
    dest = os.path.join(spike, "dl", f"fabric-server-{mc}", "fabric-server.jar")
    print("fabric server launcher", loader, installer,
          download(f"https://meta.fabricmc.net/v2/versions/loader/{mc}/{loader}/{installer}/server/jar", dest), dest)
    jdk = os.path.join(spike, "dl", "jdk25", "jdk25.zip")
    print("jdk25", download("https://api.adoptium.net/v3/binary/latest/25/ga/windows/x64/jdk/hotspot/normal/eclipse", jdk), jdk)
