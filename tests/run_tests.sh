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
for f in tools/*.sh tests/device_root_test.sh; do
  sh -n "$f"
done
bash -n tests/run_tests.sh
bash -n build.sh
if grep -v '^[[:space:]]*#' tools/heatup_root.sh tools/root_*.sh \
    | grep -qE 'thermal-engine|thermal-hal|thermal_zone|cooling_device|pwrlevel|throttling'; then
  echo "FAIL: forbidden thermal control command found in root scripts" >&2
  exit 1
fi
echo "shell syntax OK"

echo "[2/3] Compile pure Java core + tests..."
python3 tools/version.py "$OUT/AppVersion.java"
javac -encoding UTF-8 -d "$OUT" \
  --add-modules jdk.httpserver \
  "$OUT/AppVersion.java" \
  src/com/lyrnox/heatup/ExportValues.java \
  src/com/lyrnox/heatup/HeatGuard.java \
  src/com/lyrnox/heatup/HeatState.java \
  src/com/lyrnox/heatup/ModuleInfo.java \
  src/com/lyrnox/heatup/MonitorHistory.java \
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
  tests/HeatUpCoreTest.java tests/HeatGuardTest.java tests/BenchmarkTest.java tests/MonitorTest.java

echo "[3/3] Run core tests..."
java --add-modules jdk.httpserver -cp "$OUT" com.lyrnox.heatup.HeatUpCoreTest
for suite in HeatGuardTest BenchmarkTest MonitorTest; do
  java -cp "$OUT" "com.lyrnox.heatup.$suite"
done
python3 - <<'PY'
import csv, json, xml.etree.ElementTree as ET
version = ET.parse('AndroidManifest.xml').getroot().get('{http://schemas.android.com/apk/res/android}versionName')
doc = json.load(open('build/test-classes/bench_export.json', encoding='utf-8'))
assert doc['version'] == version
rows = list(csv.reader(open('build/test-classes/bench_export.csv', encoding='utf-8', newline='')))
assert len(rows) == 3, rows
assert rows[0][0] == 'timestamp_iso' and rows[0][2] == 'app_version'
assert all(len(row) == len(rows[0]) and row[2] == version for row in rows[1:])
print('JSON/CSV export validation OK')
PY

# Optional Android model checks. Only javac needs the SDK; the fixture never calls Android APIs.
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/usr/lib/android-sdk}}"
JAR="${ANDROID_JAR:-$SDK/platforms/android-36/android.jar}"
if [ -f "$JAR" ]; then
  javac -encoding UTF-8 -cp "$OUT:$JAR" -sourcepath src -d "$OUT" tests/MonitorExportTest.java
  java -cp "$OUT:$JAR" com.lyrnox.heatup.MonitorExportTest "$OUT"
  python3 - "$OUT" <<'PY'
import csv, json, pathlib, sys
folder = pathlib.Path(sys.argv[1])
doc = json.loads((folder / 'monitor.json').read_text(encoding='utf-8'))
version = json.loads((folder / 'bench_export.json').read_text(encoding='utf-8'))['version']
assert doc['version'] == version and doc['sampleCount'] == len(doc['samples']) == 600
assert doc['samples'][-1]['thermal']['sensors'][0]['tempC'] == 42.5
with (folder / 'monitor.csv').open(encoding='utf-8', newline='') as f:
    rows = list(csv.DictReader(f))
assert len(rows) == 600
for i, row in enumerate(rows):
    assert row['app_version'] == version and row['model'] == doc['device']['model'] == 'A,"B"\nC'
    assert int(row['timestamp_ms']) == doc['samples'][i]['timestampMs'] == i * 1000
    assert float(row['battery_energy_wh']) == -0.123456789
    assert row['cpu_avg_util_pct'] == '' and row['cpu1_freq_khz'] == '' and None not in row
print('600 monitor samples: JSON/CSV validation OK')
PY
else
  echo 'Monitor export test skipped: set ANDROID_JAR to enable it.'
fi
