"""Start a test server on a given level name, pre-generate a square with Chunky, stop the server.
Usage: pregen_run.py <server_dir> <java_exe> <level_name> <log_file> <center_x> <center_z> <radius> [max_seconds]
The server.properties level-name is restored afterwards.
"""
import sys, os, re, subprocess, time

server, java, level, log, cx, cz, radius = sys.argv[1:8]
max_s = float(sys.argv[8]) if len(sys.argv) > 8 else 900
here = os.path.dirname(os.path.abspath(__file__))
props = os.path.join(server, "server.properties")
original = open(props, encoding="utf-8").read()
open(props, "w", encoding="utf-8", newline="\n").write(re.sub(r"(?m)^level-name=.*$", f"level-name={level}", original))


def rcon(*cmds):
    r = subprocess.run([sys.executable, "-I", os.path.join(here, "rcon.py"), "25598", "spike-local-only", *cmds],
                       capture_output=True, text=True)
    return r.stdout


try:
    with open(log, "wb") as out:
        proc = subprocess.Popen([java, "-Xms2G", "-Xmx10G", "-jar", "fabric-server.jar", "nogui"], cwd=server,
                                stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT)
    t0 = time.time()
    while time.time() - t0 < 400:
        text = open(log, encoding="utf-8", errors="replace").read()
        if re.search(r"Done \([0-9.]+s\)", text):
            break
        if proc.poll() is not None:
            sys.exit(f"server exited early, see {log}")
        time.sleep(2)
    else:
        proc.kill()
        sys.exit("server did not start in time")
    print(f"server up after {time.time() - t0:.0f}s")
    print(rcon(f"chunky center {cx} {cz}", f"chunky radius {radius}", "chunky start").strip().splitlines()[-1])
    t1, seen, last = time.time(), False, ""
    while time.time() - t1 < max_s:
        lines = rcon("chunky progress").strip().splitlines()
        last = lines[-1] if lines else ""
        if "Processed" in last:
            seen = True
        elif seen or time.time() - t1 > 60:
            break
        time.sleep(10)
    print(f"pregen ended after {time.time() - t1:.0f}s: {last[:160]}")
    rcon("chunky cancel", "chunky confirm", "stop")
    try:
        proc.wait(timeout=120)
    except subprocess.TimeoutExpired:
        proc.kill()
    print("server stopped")
finally:
    open(props, "w", encoding="utf-8", newline="\n").write(original)
