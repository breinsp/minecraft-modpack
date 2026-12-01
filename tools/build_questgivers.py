"""Compile the quest giver mod (mods/questgivers) into mods/questgivers/build/questgivers.jar.

The mod calls Claude through the official Anthropic Java SDK. The SDK and its libraries are fetched
with Maven into .cache/ and packed inside the mod jar as nested jars, which is how Fabric mods ship
libraries. Run tools/build_zshim.py once before this: it downloads the server jar, the Fabric loader
and a JDK 25 that this script reuses.

  python tools/build_questgivers.py
"""
import glob, io, json, os, re, shutil, subprocess, sys, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE = os.path.join(ROOT, ".cache")
SRC = os.path.join(ROOT, "mods", "questgivers")
UA = "modpack-build-script/1.0"
SDK = ("com.anthropic", "anthropic-java", "3.3.0")
MAVEN = "3.9.9"
# Already provided by Minecraft or not needed at runtime; nesting a second copy would only cause conflicts.
SKIP = ("slf4j-api", "annotations-13", "error_prone_annotations", "swagger-annotations")
FABRIC_MODULES = ("fabric-command-api-v2", "fabric-entity-events-v1", "fabric-events-interaction-v0",
                  "fabric-lifecycle-events-v1", "fabric-api-base")

sys.path.insert(0, os.path.join(ROOT, "tools"))
import build_zshim  # noqa: E402  (shared helpers: find_jdk, download)


def sdk_libraries(jdk_bin):
    """Resolve the SDK and its runtime dependencies with Maven -> list of jar paths."""
    work = os.path.join(CACHE, "questgivers")
    libs = os.path.join(work, "libs")
    marker = os.path.join(work, "resolved-" + SDK[2])
    if os.path.exists(marker):
        return sorted(glob.glob(os.path.join(libs, "*.jar")))
    maven_home = os.path.join(CACHE, "maven", "apache-maven-" + MAVEN)
    if not os.path.isdir(maven_home):
        archive = build_zshim.download(
            f"https://archive.apache.org/dist/maven/maven-3/{MAVEN}/binaries/apache-maven-{MAVEN}-bin.zip",
            os.path.join(CACHE, "maven", "maven.zip"))
        shutil.unpack_archive(archive, os.path.join(CACHE, "maven"))
    os.makedirs(work, exist_ok=True)
    shutil.rmtree(libs, ignore_errors=True)
    with open(os.path.join(work, "pom.xml"), "w", encoding="utf-8") as f:
        f.write('<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>'
                "<groupId>local</groupId><artifactId>questgivers-deps</artifactId><version>1</version><dependencies>"
                f"<dependency><groupId>{SDK[0]}</groupId><artifactId>{SDK[1]}</artifactId><version>{SDK[2]}</version>"
                "</dependency></dependencies></project>")
    mvn = os.path.join(maven_home, "bin", "mvn.cmd" if os.name == "nt" else "mvn")
    env = dict(os.environ, JAVA_HOME=os.path.dirname(jdk_bin))
    subprocess.run([mvn, "-q", "-B", "dependency:copy-dependencies", "-DincludeScope=runtime",
                    "-DoutputDirectory=libs"], cwd=work, env=env, check=True)
    open(marker, "w").close()
    return sorted(glob.glob(os.path.join(libs, "*.jar")))


def fabric_modules():
    """Unpack the Fabric API modules the mod compiles against from the pack's Fabric API jar."""
    with open(os.path.join(ROOT, "pack", "lock.json"), encoding="utf-8") as f:
        entry = json.load(f)["files"]["fabric-api"]
    jar = glob.glob(os.path.join(CACHE, "downloads", "*" + entry["filename"]))
    if not jar:
        raise SystemExit("Fabric API is not downloaded yet: run python tools/build_pack.py build first")
    out = os.path.join(CACHE, "questgivers", "fabric-" + entry["version"].replace("+", "_"))
    if not os.path.isdir(out):
        os.makedirs(out)
        with zipfile.ZipFile(jar[0]) as z:
            for name in z.namelist():
                if name.endswith(".jar") and os.path.basename(name).startswith(FABRIC_MODULES):
                    with open(os.path.join(out, os.path.basename(name)), "wb") as f:
                        f.write(z.read(name))
    return sorted(glob.glob(os.path.join(out, "*.jar")))


def pack_mods(*slugs):
    """Jars of other mods in the pack that this mod calls directly."""
    with open(os.path.join(ROOT, "pack", "lock.json"), encoding="utf-8") as f:
        files = json.load(f)["files"]
    out = []
    for slug in slugs:
        hits = glob.glob(os.path.join(CACHE, "downloads", "*" + files[slug]["filename"]))
        if not hits:
            raise SystemExit(f"{slug} is not downloaded yet: run python tools/build_pack.py build first")
        out.append(hits[0])
    return out


def as_fabric_library(path):
    """Fabric only loads nested jars that carry a fabric.mod.json; add a minimal one to a library jar."""
    name = os.path.basename(path)[:-4]
    m = re.match(r"(.+?)-(\d[\w.\-+]*)$", name)
    artifact, version = (m.group(1), m.group(2)) if m else (name, "1.0.0")
    mod_id = "qg_" + re.sub(r"[^a-z0-9_]", "_", artifact.lower())[:50]
    meta = {"schemaVersion": 1, "id": mod_id, "version": version, "name": artifact,
            "description": "Library packed with the quest giver mod.", "custom": {"fabric-loom:generated": True}}
    buf = io.BytesIO()
    with zipfile.ZipFile(path) as src, zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as dst:
        for item in src.infolist():
            if item.filename != "fabric.mod.json":
                dst.writestr(item, src.read(item.filename))
        dst.writestr("fabric.mod.json", json.dumps(meta))
    return name + ".jar", buf.getvalue()


def main():
    jdk = build_zshim.find_jdk()
    exe = ".exe" if os.name == "nt" else ""
    minecraft = glob.glob(os.path.join(CACHE, "minecraft", "*", "unpacked", "**", "*.jar"), recursive=True)
    loader = glob.glob(os.path.join(CACHE, "fabric", "fabric-loader-*.jar"))
    if not minecraft or not loader:
        raise SystemExit("Run python tools/build_zshim.py first (it downloads the server jar and the Fabric loader)")
    sdk = sdk_libraries(jdk)
    classpath = os.pathsep.join(minecraft + loader + fabric_modules() + pack_mods("village-bounties", "minecraft-comes-alive-reborn") + sdk)

    build = os.path.join(SRC, "build")
    shutil.rmtree(build, ignore_errors=True)
    classes = os.path.join(build, "classes")
    os.makedirs(classes)
    sources = glob.glob(os.path.join(SRC, "src", "**", "*.java"), recursive=True)
    subprocess.run([os.path.join(jdk, "javac" + exe), "-nowarn", "--release", "25", "-d", classes, "-cp", classpath,
                    *sources], check=True)

    nested = [as_fabric_library(p) for p in sdk if not os.path.basename(p).startswith(SKIP)]
    with open(os.path.join(SRC, "resources", "fabric.mod.json"), encoding="utf-8") as f:
        meta = json.load(f)
    meta["jars"] = [{"file": "META-INF/jars/" + name} for name, _ in nested]
    out = os.path.join(build, "questgivers.jar")
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("fabric.mod.json", json.dumps(meta, indent=2))
        for dp, _, fn in os.walk(classes):
            for n in fn:
                full = os.path.join(dp, n)
                z.write(full, os.path.relpath(full, classes).replace("\\", "/"))
        for name, data in nested:
            z.writestr(zipfile.ZipInfo("META-INF/jars/" + name), data, zipfile.ZIP_STORED)
    print(f"built {out} ({os.path.getsize(out) / 1e6:.0f} MB, {len(nested)} libraries inside)")


if __name__ == "__main__":
    main()
