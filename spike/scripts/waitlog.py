"""Wait until a regex appears in a log file (or a failure regex, or timeout), then print a digest.
Usage: waitlog.py <logfile> <success_regex> <timeout_seconds> [<fail_regex>]
Exit code: 0 success, 1 failure pattern, 2 timeout.
"""
import re, sys, time, os

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
path, ok_re, timeout = sys.argv[1], re.compile(sys.argv[2]), float(sys.argv[3])
fail_re = re.compile(sys.argv[4]) if len(sys.argv) > 4 else None
deadline = time.time() + timeout
status = 2
while time.time() < deadline:
    text = open(path, encoding="utf-8", errors="replace").read() if os.path.exists(path) else ""
    if ok_re.search(text):
        status = 0
        break
    if fail_re and fail_re.search(text):
        status = 1
        break
    time.sleep(2)
text = open(path, encoding="utf-8", errors="replace").read() if os.path.exists(path) else ""
lines = text.splitlines()
print(f"status={['OK', 'FAILED', 'TIMEOUT'][status]} lines={len(lines)}")
bad = [l for l in lines if re.search(r"ERROR|Exception|Caused by|Failed|Couldn't|Unknown|Missing|WARN.*(pack|registry|parse)", l)]
print(f"--- {len(bad)} problem lines (first 60) ---")
for l in bad[:60]:
    print(l[:400])
print("--- tail ---")
for l in lines[-12:]:
    print(l[:300])
sys.exit(status)
