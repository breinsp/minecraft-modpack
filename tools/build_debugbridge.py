"""Compile the debug bridge (mods/debugbridge), a client-only development helper, and install it
into the local game folder dist/client/mods. It is deliberately not part of the pack players get.

  python tools/build_debugbridge.py

Needs tools/build_zshim.py and tools/build_pack.py client to have run once (JDK, libraries, Fabric API).
"""
import glob, io, json, os, shutil, subprocess, sys, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE = os.path.join(ROOT, ".cache")
SRC = os.path.join(ROOT, "mods", "debugbridge")
FABRIC_MODULES = ("fabric-lifecycle-events-v1", "fabric-message-api-v1", "fabric-api-base")

sys.path.insert(0, os.path.join(ROOT, "tools"))
import build_zshim  # noqa: E402  (shared helpers: find_jdk, download, get_json)


def main():
    with open(os.path.join(ROOT, "pack", "lock.json"), encoding="utf-8") as f:
        lock = json.load(f)
    mc = lock["pack"]["minecraft"]
    # The client jar has the rendering and screen classes the server jar lacks.
    manifest = build_zshim.get_json("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
    meta = build_zshim.get_json(next(v["url"] for v in manifest["versions"] if v["id"] == mc))
    client = build_zshim.download(meta["downloads"]["client"]["url"], os.path.join(CACHE, "minecraft", mc, "client.jar"))
    libraries = [p for p in glob.glob(os.path.join(CACHE, "minecraft", mc, "unpacked", "**", "*.jar"), recursive=True)
                 if os.sep + "versions" + os.sep not in p]
    loader = glob.glob(os.path.join(CACHE, "fabric", "fabric-loader-*.jar"))
    fabric_api = glob.glob(os.path.join(CACHE, "downloads", "*" + lock["files"]["fabric-api"]["filename"]))
    if not libraries or not loader or not fabric_api:
        raise SystemExit("Run python tools/build_zshim.py and python tools/build_pack.py build first")
    modules = os.path.join(CACHE, "debugbridge", "fabric")
    if not os.path.isdir(modules):
        os.makedirs(modules)
        with zipfile.ZipFile(fabric_api[0]) as z:
            for name in z.namelist():
                if name.endswith(".jar") and os.path.basename(name).startswith(FABRIC_MODULES):
                    with open(os.path.join(modules, os.path.basename(name)), "wb") as f:
                        f.write(z.read(name))
    classpath = os.pathsep.join([client] + libraries + loader + glob.glob(os.path.join(modules, "*.jar")))

    jdk = build_zshim.find_jdk()
    exe = ".exe" if os.name == "nt" else ""
    build = os.path.join(SRC, "build")
    shutil.rmtree(build, ignore_errors=True)
    classes = os.path.join(build, "classes")
    os.makedirs(classes)
    sources = glob.glob(os.path.join(SRC, "src", "**", "*.java"), recursive=True)
    subprocess.run([os.path.join(jdk, "javac" + exe), "-nowarn", "--release", "25", "-d", classes, "-cp", classpath,
                    *sources], check=True)
    shutil.copy(os.path.join(SRC, "resources", "fabric.mod.json"), classes)
    out = os.path.join(build, "debugbridge.jar")
    subprocess.run([os.path.join(jdk, "jar" + exe), "--create", "--file", out, "-C", classes, "."], check=True)
    print("built", out)
    target = os.path.join(ROOT, "dist", "client", "mods")
    if os.path.isdir(target):
        shutil.copy(out, os.path.join(target, "debugbridge.jar"))
        print("installed into", target)
    else:
        print("dist/client does not exist yet (python tools/build_pack.py client); not installed")


if __name__ == "__main__":
    main()
