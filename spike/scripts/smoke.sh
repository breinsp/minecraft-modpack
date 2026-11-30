#!/usr/bin/env bash
# Start the server in spike/server-smoke with some mods disabled, report whether world creation finishes.
# Usage (from spike/): smoke.sh <run-name> [jar-name-pattern ...]   patterns are disabled for this run
set -uo pipefail
RUN="$1"; shift
S=server-smoke
JAVA=$(ls -d "$PWD"/tools/jdk-25*/bin/java.exe | head -1)
mkdir -p $S/disabled
mv $S/disabled/*.jar $S/mods/ 2>/dev/null || true
for pat in "$@"; do mv $S/mods/*${pat}*.jar $S/disabled/ 2>/dev/null || echo "no jar matches $pat"; done
rm -rf $S/world/dimensions $S/world/level.dat* $S/world/data $S/world/players $S/world/session.lock $S/logs
(cd $S && "$JAVA" -Xms2G -Xmx8G -jar fabric-server-launch.jar nogui < /dev/null > "../logs/$RUN.log" 2>&1 &)
python -I scripts/waitlog.py "logs/$RUN.log" 'Done \([0-9.]+s\)' 330 'Server thread/WARN]: Failed to get system info for Process Resident|Failed to start|Crash report|Incompatible mods|Registry loading errors' > "logs/$RUN-digest.txt"
echo "$RUN disabled=[$*] -> $(head -1 logs/$RUN-digest.txt) $(grep -o 'Done ([0-9.]*s)' logs/$RUN.log | head -1)"
PID=$("$PWD"/tools/jdk-25*/bin/jcmd.exe -l | grep fabric-server | cut -d' ' -f1)
if grep -q 'Done (' "logs/$RUN.log"; then python -I scripts/rcon.py 25598 spike-local-only stop > /dev/null 2>&1; sleep 8; fi
PID=$("$PWD"/tools/jdk-25*/bin/jcmd.exe -l | grep fabric-server | cut -d' ' -f1)
[ -n "$PID" ] && taskkill //PID $PID //F > /dev/null 2>&1
sleep 2
