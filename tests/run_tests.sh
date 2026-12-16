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
for f in tools/*.sh tests/run_tests.sh tests/device_root_test.sh build.sh; do
  if [ "${f##*.}" = "sh" ] && [ "$f" != "build.sh" ]; then
    sh -n "$f"
  fi
done
bash -n build.sh
if grep -v '^[[:space:]]*#' tools/heatup_root.sh tools/root_*.sh \
    | grep -qE 'thermal-engine|thermal-hal|thermal_zone|cooling_device|pwrlevel|throttling'; then
  echo "FAIL: forbidden thermal control command found in root scripts" >&2
  exit 1
fi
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
  src/com/lyrnox/heatup/BenchmarkStats.java \
  src/com/lyrnox/heatup/BenchmarkResult.java \
  src/com/lyrnox/heatup/BenchmarkExport.java \
  tests/HeatUpCoreTest.java

echo "[3/3] Run core tests..."
java --add-modules jdk.httpserver -cp "$OUT" com.lyrnox.heatup.HeatUpCoreTest
python3 - <<'PY'
import csv, json
json.load(open('build/test-classes/bench_export.json', encoding='utf-8'))
rows = list(csv.reader(open('build/test-classes/bench_export.csv', encoding='utf-8', newline='')))
assert len(rows) == 3, rows
assert rows[0][0] == 'timestamp_iso' and rows[0][2] == 'app_version'
print('JSON/CSV export validation OK')
PY
