#!/usr/bin/env bash
# Runs the engine tests on any computer with a JDK. No Android tools needed.
set -euo pipefail
cd "$(dirname "$0")/.."
JAVAC=${JAVAC:-javac}
out=$(mktemp -d)
src=java/dev/textstyler
$JAVAC -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d "$out" $src/Config.java $src/Engine.java $src/Style.java \
    $src/Controller.java $src/Cli.java tests/EngineTest.java
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$out" dev.textstyler.EngineTest module/config.default.ini
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$out" dev.textstyler.Cli check module/config.default.ini
for f in module/*.sh; do [ ! -e "$f" ] || sh -n "$f"; done
