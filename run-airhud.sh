#!/usr/bin/env bash
set -euo pipefail

# AirHUD - Touchless Gesture Virtual OS
# Author: Tom Sebastian | Reg No: 2117250020487

mvn -q compile
CP_FILE="target/classpath.txt"
if [[ ! -f "$CP_FILE" || pom.xml -nt "$CP_FILE" ]]; then
    mvn -q dependency:build-classpath -Dmdep.outputFile="$CP_FILE"
fi

CP="target/classes:$(cat "$CP_FILE")"
exec java \
    -Dsun.java2d.opengl=true \
    -Dsun.java2d.noddraw=true \
    -cp "$CP" \
    com.airhud.AirHudApp "$@"

