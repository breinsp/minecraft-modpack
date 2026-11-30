"""Start a test server on a given level name, pre-generate one or more squares with Chunky, stop it.
Usage: pregen_run.py <server_dir> <java_exe> <level_name> <log_file> <radius> <centers> [max_seconds_per_center]
  centers: "x:z,x:z,..."  (block coordinates)
RCON port and password are read from the server's server.properties, so two servers with different
ports can run at the same time. The level-name in server.properties is restored afterwards.
"""
import sys, os, re, subprocess, time

server, java, level, log, radius, centers = sys.argv[1:7]
max_s = float(sys.argv[7]) if len(sys.argv) > 7 else 600
centers = [tuple(c.split(":")) for c in centers.split(",")]
here = os.path.dirname(os.path.abspath(__file__))
props = os.path.join(server, "server.properties")
original = open(props, encoding="utf-8").read()
port = re.search(r"(?m)^rcon\.port=(\d+)", original).group(1)
password = re.search(r"(?m)^rcon\.password=(.*)$", original).group(1).strip()
open(props, "w", encoding="utf-8", newline="\n").write(re.sub(r"(?m)^level-name=.*$", f"level-name={level}", original))


def rcon(*cmds):
    r = subprocess.run([sys.executable, "-I", os.path.join(here, "rcon.py"), port, password, *cmds],
                       capture_output=True, text=True)
    return r.stdout


try:
    with open(log, "wb") as out:
        jar = next(n for n in ("fabric-server-launch.jar", "fabric-server.jar") if os.path.exists(os.path.join(server, n)))
        proc = subprocess.Popen([java, "-Xms2G", "-Xmx10G", "-jar", jar, "nogui"], cwd=server,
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
    print(f"server up after {time.time() - t0:.0f}s", flush=True)
    for cx, cz in centers:
        rcon(f"chunky center {cx} {cz}", f"chunky radius {radius}", "chunky start")
        t1, seen, last = time.time(), False, ""
        while time.time() - t1 < max_s:
            lines = rcon("chunky progress").strip().splitlines()
            last = lines[-1] if lines else ""
            if "Processed" in last:
                seen = True
            elif seen or time.time() - t1 > 45:
                break
            time.sleep(5)
        else:
            rcon("chunky cancel", "chunky confirm")
            last = "TIMED OUT: " + last
        print(f"center {cx},{cz}: {time.time() - t1:.0f}s  {last[:120]}", flush=True)
    rcon("stop")
    try:
        proc.wait(timeout=180)
    except subprocess.TimeoutExpired:
        proc.kill()
    print(f"server stopped, total {time.time() - t0:.0f}s", flush=True)
finally:
    open(props, "w", encoding="utf-8", newline="\n").write(original)
