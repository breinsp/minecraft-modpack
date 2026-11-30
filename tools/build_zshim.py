"""Compile the helper mod (mods/zshim) into mods/zshim/build/zshim.jar.

Minecraft 26.x ships unobfuscated, so the mod compiles directly against the official server jar.
Downloads into .cache/ on first run: the vanilla server jar, the Fabric loader, and a JDK 25 if
none is on PATH or in JAVA_HOME.

  python tools/build_zshim.py
"""
import glob, json, os, platform, shutil, subprocess, sys, tomllib, urllib.request, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE = os.path.join(ROOT, ".cache")
UA = "modpack-build-script/1.0"
SRC = os.path.join(ROOT, "mods", "zshim")


def get_json(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=60) as r:
        return json.load(r)


def download(url, dest):
    if not os.path.exists(dest):
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        subprocess.run(["curl", "-sSfL", "-A", UA, "-o", dest, url], check=True)
    return dest


def java_major(exe):
    try:
        out = subprocess.run([exe, "-version"], capture_output=True, text=True).stderr
        return int(out.split('"')[1].split(".")[0])
    except Exception:
        return 0


def find_jdk():
    """-> directory containing javac and jar for Java 25 or newer"""
    exe = ".exe" if os.name == "nt" else ""
    candidates = [os.path.join(os.environ.get("JAVA_HOME", ""), "bin")] if os.environ.get("JAVA_HOME") else []
    candidates += [os.path.dirname(p) for p in [shutil.which("javac")] if p]
    candidates += glob.glob(os.path.join(CACHE, "jdk", "*", "bin")) + glob.glob(os.path.join(CACHE, "jdk", "*", "Contents", "Home", "bin"))
    for c in candidates:
        if os.path.exists(os.path.join(c, "javac" + exe)) and java_major(os.path.join(c, "java" + exe)) >= 25:
            return c
    system = {"Windows": "windows", "Linux": "linux", "Darwin": "mac"}[platform.system()]
    arch = {"AMD64": "x64", "x86_64": "x64", "arm64": "aarch64", "aarch64": "aarch64"}[platform.machine()]
    archive = download(f"https://api.adoptium.net/v3/binary/latest/25/ga/{system}/{arch}/jdk/hotspot/normal/eclipse",
                       os.path.join(CACHE, "jdk", "jdk25" + (".zip" if system == "windows" else ".tar.gz")))
    shutil.unpack_archive(archive, os.path.join(CACHE, "jdk"))
    return find_jdk()


def main():
    with open(os.path.join(ROOT, "pack", "manifest.toml"), "rb") as f:
        pack = tomllib.load(f)["pack"]
    mc, loader = pack["minecraft"], pack["fabric_loader"]
    manifest = get_json("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
    meta = get_json(next(v["url"] for v in manifest["versions"] if v["id"] == mc))
    bundle = download(meta["downloads"]["server"]["url"], os.path.join(CACHE, "minecraft", mc, "server.jar"))
    libs = os.path.join(CACHE, "minecraft", mc, "unpacked")
    if not os.path.isdir(libs):
        with zipfile.ZipFile(bundle) as z:
            z.extractall(libs, [n for n in z.namelist() if n.endswith(".jar")])
    fabric = download(f"https://maven.fabricmc.net/net/fabricmc/fabric-loader/{loader}/fabric-loader-{loader}.jar",
                      os.path.join(CACHE, "fabric", f"fabric-loader-{loader}.jar"))
    classpath = os.pathsep.join(glob.glob(os.path.join(libs, "**", "*.jar"), recursive=True) + [fabric])

    jdk = find_jdk()
    exe = ".exe" if os.name == "nt" else ""
    build = os.path.join(SRC, "build")
    shutil.rmtree(build, ignore_errors=True)
    classes = os.path.join(build, "classes")
    os.makedirs(classes)
    sources = glob.glob(os.path.join(SRC, "src", "**", "*.java"), recursive=True)
    subprocess.run([os.path.join(jdk, "javac" + exe), "-nowarn", "--release", "25", "-d", classes, "-cp", classpath, *sources], check=True)
    shutil.copy(os.path.join(SRC, "resources", "fabric.mod.json"), classes)
    out = os.path.join(build, "zshim.jar")
    subprocess.run([os.path.join(jdk, "jar" + exe), "--create", "--file", out, "-C", classes, "."], check=True)
    print("built", out)


if __name__ == "__main__":
    main()
