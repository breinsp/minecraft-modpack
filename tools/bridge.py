"""Talk to the debug bridge running inside the local Minecraft client (mods/debugbridge).

  python tools/bridge.py state
  python tools/bridge.py screen
  python tools/bridge.py chat [n]
  python tools/bridge.py shot <file.png> [scale]
  python tools/bridge.py cmd <command without slash...>
  python tools/bridge.py say <chat text...>
  python tools/bridge.py look <yaw> <pitch>
  python tools/bridge.py face <entity name part>
  python tools/bridge.py use [entity name part]
  python tools/bridge.py hold <forward|back|left|right|jump|sneak|sprint|attack> <ticks>
  python tools/bridge.py click <button text part | #index>
  python tools/bridge.py type <text...>
  python tools/bridge.py close

The token is read from dist/client/config/debugbridge.json, which the mod writes on first start.
"""
import json, os, sys, urllib.error, urllib.parse, urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def call(path, body=None, raw=False):
    with open(os.path.join(ROOT, "dist", "client", "config", "debugbridge.json"), encoding="utf-8") as f:
        cfg = json.load(f)
    req = urllib.request.Request(f"http://127.0.0.1:{cfg['port']}{path}",
                                 data=None if body is None else body.encode("utf-8"),
                                 headers={"X-Bridge-Token": cfg["token"]}, method="GET" if body is None else "POST")
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            data = r.read()
    except urllib.error.HTTPError as e:
        data = e.read()
    return data if raw else json.loads(data.decode("utf-8"))


def main():
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    a = sys.argv[1:]
    if not a:
        sys.exit(__doc__)
    q = urllib.parse.quote
    op, rest = a[0], a[1:]
    if op == "shot":
        data = call("/screenshot?scale=" + (rest[1] if len(rest) > 1 else "1"), raw=True)
        os.makedirs(os.path.dirname(os.path.abspath(rest[0])), exist_ok=True)
        with open(rest[0], "wb") as f:
            f.write(data)
        print(f"{len(data)} bytes -> {rest[0]}" if data[:4] == b"\x89PNG" else data.decode("utf-8", "replace"))
        return
    if op == "cmd":
        out = call("/command", " ".join(rest))
    elif op == "say":
        out = call("/say", " ".join(rest))
    elif op == "chat":
        out = call("/chat?n=" + (rest[0] if rest else "30"))
    elif op == "look":
        out = call(f"/look?yaw={rest[0]}&pitch={rest[1]}")
    elif op in ("face", "use"):
        out = call(f"/{op}" + ("?name=" + q(" ".join(rest)) if rest else ""))
    elif op == "hold":
        out = call(f"/hold?key={rest[0]}&ticks={rest[1]}")
    elif op == "click":
        t = " ".join(rest)
        out = call("/click?index=" + t[1:] if t.startswith("#") else "/click?label=" + q(t))
    elif op == "type":
        out = call("/type", " ".join(rest))
    else:
        out = call("/" + op)
    print(json.dumps(out, indent=1, ensure_ascii=False))


if __name__ == "__main__":
    main()
