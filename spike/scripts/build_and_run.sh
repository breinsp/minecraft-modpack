#!/usr/bin/env bash
# Rebuild the helper mod, re-convert Still Life, reset the test world and start the 26.2 test server.
# Usage: build_and_run.sh <run-name>   (run from the spike directory; server keeps running in the background)
set -euo pipefail
RUN="$1"
J="$PWD/tools/jdk-25.0.5.1+2/bin"
S=server-26.2
CP="$S/versions/26.2/server-26.2.jar;$(find $S/libraries -name '*.jar' | tr '\n' ';')"
rm -rf zshim/build && mkdir -p zshim/build/classes
"$J/javac" -nowarn -d zshim/build/classes -cp "$CP" zshim/src/spike/zshim/*.java
cp zshim/resources/fabric.mod.json zshim/build/classes/
"$J/jar" --create --file zshim/build/zshim-0.0.1.jar -C zshim/build/classes .
cp zshim/build/zshim-0.0.1.jar $S/mods/
python -I scripts/port_still_life.py work/still-life-0.3 work/still-life-26.2 work/lithosphere-${LITHO:-1.9} work/vanilla-26.2
rm -rf $S/world && mkdir -p $S/world/datapacks
cp -r work/still-life-26.2 $S/world/datapacks/still_life
(cd $S && "$J/java" -Xms2G -Xmx10G -jar fabric-server.jar nogui < /dev/null > "../logs/$RUN.log" 2>&1 &)
python -I scripts/waitlog.py "logs/$RUN.log" 'Done \([0-9.]+s\)' 400 'Failed to start|Crash report|Incompatible mods|Registry loading errors|Stopping server' > "logs/$RUN-digest.txt" || true
head -1 "logs/$RUN-digest.txt"
python -I scripts/errsum.py "logs/$RUN.log" 2 | cut -c1-600
