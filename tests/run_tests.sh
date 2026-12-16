#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

if [ -z "${JAVA_HOME:-}" ] && [ -d /usr/lib/jvm/java-17-openjdk-arm64 ]; then
  JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
fi
if [ -n "${JAVA_HOME:-}" ] && [ -d "$JAVA_HOME/bin" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi

OUT="$ROOT/build/test-classes"
rm -rf "$OUT"
mkdir -p "$OUT"

echo "[1/3] Shell syntax check..."
for f in tools/*.sh tests/run_tests.sh build.sh; do
  if [ "${f##*.}" = "sh" ] && [ "$f" != "build.sh" ]; then
    sh -n "$f"
  fi
done
bash -n build.sh
echo "shell syntax OK"

echo "[2/3] Compile pure Java core + tests..."
javac -encoding UTF-8 -d "$OUT" \
  --add-modules jdk.httpserver \
  src/com/lyrnox/heatup/LoadModule.java \
  src/com/lyrnox/heatup/LoadSettings.java \
  src/com/lyrnox/heatup/HeatConfig.java \
  src/com/lyrnox/heatup/TrafficBudget.java \
  src/com/lyrnox/heatup/NetworkBurner.java \
  src/com/lyrnox/heatup/CpuBurner.java \
  src/com/lyrnox/heatup/ThermalClassifier.java \
  tests/HeatUpCoreTest.java

echo "[3/3] Run core tests..."
java --add-modules jdk.httpserver -cp "$OUT" com.lyrnox.heatup.HeatUpCoreTest
