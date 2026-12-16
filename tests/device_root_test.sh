#!/system/bin/sh
# Device-side safety/robustness test for tools/heatup_root.sh (run as uid 0).
DIR=$(cd "$(dirname "$0")" && pwd)
SCRIPT="$DIR/heatup_root.sh"
STATE_DIR=/data/local/tmp/heatup_root_states
POINTER=/data/local/tmp/heatup_root_current
LOCK=/data/local/tmp/heatup_root.lock
LOG=/data/local/tmp/heatup_root_test.log
: > "$LOG"
PASS=0
FAIL=0

log() { echo "$*" >> "$LOG"; }
ok() { PASS=$((PASS + 1)); log "PASS: $*"; }
bad() { FAIL=$((FAIL + 1)); log "FAIL: $*"; }
check() {
  if [ "$1" = "0" ]; then ok "$2"; else bad "$2"; fi
}

APP_PID=$(pidof com.lyrnox.heatup 2>/dev/null)
log "app_pid=$APP_PID version=$(sh "$SCRIPT" status | grep '^VERSION=' | head -1)"

thermal_snapshot() {
  s="thermal=$(getprop init.svc.thermal-engine) hal=$(getprop init.svc.vendor.thermal-hal)"
  zm=""
  for z in /sys/class/thermal/thermal_zone*; do
    [ -r "$z/mode" ] && zm="$zm$(basename "$z")=$(cat "$z/mode" 2>/dev/null);"
  done
  cm=""
  for c in /sys/class/thermal/cooling_device*; do
    [ -r "$c/cur_state" ] && cm="$cm$(basename "$c")=$(cat "$c/cur_state" 2>/dev/null);"
  done
  echo "$s|zones=$zm|cool=$cm|kgsl_throttling=$(cat /sys/class/kgsl/kgsl-3d0/throttling 2>/dev/null)|pwr=$(cat /sys/class/kgsl/kgsl-3d0/min_pwrlevel 2>/dev/null),$(cat /sys/class/kgsl/kgsl-3d0/max_pwrlevel 2>/dev/null)"
}

gov_snapshot() {
  out=""
  for p in /sys/devices/system/cpu/cpufreq/policy*; do
    [ -d "$p" ] || continue
    out="$out$(basename "$p")=$(cat "$p/scaling_governor" 2>/dev/null);"
  done
  echo "$out"
}

cg_snapshot() {
  if [ -n "$APP_PID" ] && [ -d "/proc/$APP_PID" ]; then
    cg=$(grep '^0::' "/proc/$APP_PID/cgroup" 2>/dev/null | cut -d: -f3)
    if [ -n "$cg" ] && [ -f "/sys/fs/cgroup$cg/cgroup.freeze" ]; then
      echo "$(stat -c '%u:%g:%a' "/sys/fs/cgroup$cg/cgroup.freeze" 2>/dev/null)"
      return
    fi
  fi
  echo "N/A"
}

BEFORE_GOV=$(gov_snapshot)
BEFORE_THERMAL=$(thermal_snapshot)
BEFORE_CG=$(cg_snapshot)
log "before_gov=$BEFORE_GOV"
log "before_cg=$BEFORE_CG"

# 1. Apply / verify / restore
OUT=$(sh "$SCRIPT" apply "$APP_PID" 2>&1); RC=$?
log "apply1 rc=$RC out=$OUT"
check "$RC" "apply returns 0"
echo "$OUT" | grep -q 'VERSION=2.1.0' && ok "apply reports VERSION=2.1.0" || bad "apply version"
STATE=$(echo "$OUT" | grep '^STATE_FILE=' | head -1 | cut -d= -f2-)
[ -n "$STATE" ] && [ -f "$STATE" ] && ok "state file created" || bad "state file missing"
[ "$(stat -c '%a' "$STATE_DIR" 2>/dev/null)" = "700" ] && ok "state dir mode 700" || bad "state dir mode $(stat -c '%a' "$STATE_DIR" 2>/dev/null)"
[ "$(stat -c '%a' "$STATE" 2>/dev/null)" = "600" ] && ok "state file mode 600" || bad "state file mode $(stat -c '%a' "$STATE" 2>/dev/null)"
[ "$(cat "$POINTER" 2>/dev/null)" = "$STATE" ] && ok "pointer points to state" || bad "pointer mismatch"
echo "$(gov_snapshot)" | grep -q 'performance' && ok "governor switched to performance" || bad "governor not performance: $(gov_snapshot)"
[ "$(getprop init.svc.thermal-engine)" = "running" ] && ok "thermal-engine still running" || bad "thermal-engine not running"
[ "$(getprop init.svc.vendor.thermal-hal)" = "running" ] && ok "thermal-hal still running" || bad "thermal-hal not running"

# 2. Apply twice: previous state is recovered first, only one state file remains
OUT2=$(sh "$SCRIPT" apply "$APP_PID" 2>&1); RC2=$?
log "apply2 rc=$RC2 out=$OUT2"
check "$RC2" "second apply returns 0"
COUNT=$(ls "$STATE_DIR" 2>/dev/null | grep -c 'state_.*\.env$')
[ "$COUNT" = "1" ] && ok "only one state file after repeated apply" || bad "state file count=$COUNT"

# 3. Restore
OUT3=$(sh "$SCRIPT" restore 2>&1); RC3=$?
log "restore rc=$RC3 out=$OUT3"
check "$RC3" "restore returns 0"
echo "$OUT3" | grep -q '^RESTORED$' && ok "restore prints RESTORED" || bad "restore output"
[ "$(gov_snapshot)" = "$BEFORE_GOV" ] && ok "governors restored" || bad "governors not restored: $(gov_snapshot) vs $BEFORE_GOV"
[ "$(cg_snapshot)" = "$BEFORE_CG" ] && ok "cgroup owner/mode restored" || bad "cgroup not restored: $(cg_snapshot) vs $BEFORE_CG"
[ ! -f "$POINTER" ] && ok "pointer removed after restore" || bad "pointer still exists"
[ "$(ls "$STATE_DIR" 2>/dev/null | grep -c 'state_.*\.env$')" = "0" ] && ok "state files removed" || bad "state files remain"

# 4. Restore idempotent
OUT4=$(sh "$SCRIPT" restore 2>&1); RC4=$?
check "$RC4" "second restore is idempotent"

# 5. Recover after apply
sh "$SCRIPT" apply "$APP_PID" >/dev/null 2>&1
OUT5=$(sh "$SCRIPT" recover 2>&1); RC5=$?
log "recover rc=$RC5 out=$OUT5"
check "$RC5" "recover returns 0"
[ "$(gov_snapshot)" = "$BEFORE_GOV" ] && ok "recover restored governors" || bad "recover governors"
[ ! -f "$POINTER" ] && ok "recover removed pointer" || bad "recover pointer"

# 6. Stale lock from unrelated live PID (PID reuse case)
sleep 30 &
SPID=$!
mkdir -p "$LOCK"
echo "$SPID" > "$LOCK/pid"
date +%s > "$LOCK/ts"
OUT6=$(sh "$SCRIPT" apply "$APP_PID" 2>&1); RC6=$?
log "stale-lock apply rc=$RC6 out=$OUT6"
check "$RC6" "stale lock from unrelated PID is recovered"
[ ! -d "$LOCK" ] && ok "stale lock removed" || bad "stale lock remains"
sh "$SCRIPT" restore >/dev/null 2>&1
kill "$SPID" 2>/dev/null

# 7. Active lock held by another heatup_root.sh command
HOLDER_DIR=/data/local/tmp/heatup_root_holder
mkdir -p "$HOLDER_DIR"
echo 'sleep 20' > "$HOLDER_DIR/heatup_root.sh"
sh "$HOLDER_DIR/heatup_root.sh" &
LPID=$!
sleep 0.2
if [ -r "/proc/$LPID/cmdline" ] && tr '\0' ' ' < "/proc/$LPID/cmdline" | grep -q 'heatup_root.sh'; then
  mkdir -p "$LOCK"
  echo "$LPID" > "$LOCK/pid"
  date +%s > "$LOCK/ts"
  OUT7=$(sh "$SCRIPT" apply "$APP_PID" 2>&1); RC7=$?
  log "active-lock apply rc=$RC7 out=$OUT7"
  [ "$RC7" != "0" ] && ok "active lock rejects concurrent apply" || bad "active lock accepted concurrent apply"
  [ -d "$LOCK" ] && ok "concurrent apply did not delete active lock" || bad "active lock was removed"
  kill "$LPID" 2>/dev/null
  rm -rf "$LOCK"
  rm -rf "$HOLDER_DIR"
else
  log "SKIP: could not build active-lock process"
  kill "$LPID" 2>/dev/null
  rm -rf "$HOLDER_DIR"
fi

# 8. Corrupt state file must be kept and return non-zero
mkdir -p "$STATE_DIR"
CORRUPT="$STATE_DIR/state_9999999999_corrupt.env"
printf 'cpu|/sys/devices/system/cpu/cpufreq/policy0/scaling_governor|%s\ncpu|/tmp/not_allowed/scaling_governor|walt\n' \
  "$(cat /sys/devices/system/cpu/cpufreq/policy0/scaling_governor 2>/dev/null)" > "$CORRUPT"
printf '%s\n' "$CORRUPT" > "$POINTER"
OUT8=$(sh "$SCRIPT" recover 2>&1); RC8=$?
log "corrupt recover rc=$RC8 out=$OUT8"
[ "$RC8" != "0" ] && ok "corrupt state returns non-zero" || bad "corrupt state returned 0"
[ -f "$CORRUPT" ] && ok "corrupt state file kept" || bad "corrupt state file deleted"
[ -f "$POINTER" ] && ok "pointer kept for corrupt state" || bad "pointer removed for corrupt state"
echo "$OUT8" | grep -q 'corrupt state' && ok "corrupt state reason logged" || bad "corrupt state reason missing"
rm -f "$CORRUPT"
sh "$SCRIPT" recover >/dev/null 2>&1
[ ! -f "$POINTER" ] && ok "pointer cleaned after corrupt file removed" || bad "pointer still present"

# 9. Leftover tmp file is cleaned and invalid pid is ignored
printf 'partial' > "$STATE_DIR/state_9999999999_dead.env.tmp"
OUT9=$(sh "$SCRIPT" apply notapid 2>&1); RC9=$?
log "invalid-pid apply rc=$RC9 out=$OUT9"
check "$RC9" "invalid pid is tolerated"
[ ! -f "$STATE_DIR/state_9999999999_dead.env.tmp" ] && ok "stale tmp file cleaned" || bad "stale tmp file remains"
sh "$SCRIPT" restore >/dev/null 2>&1

# 10. Thermal safety snapshot unchanged
AFTER_THERMAL=$(thermal_snapshot)
if [ "$BEFORE_THERMAL" = "$AFTER_THERMAL" ]; then
  ok "thermal services/zones/cooling/throttling/pwrlevel unchanged"
else
  bad "thermal snapshot changed"
  log "before_thermal=$BEFORE_THERMAL"
  log "after_thermal=$AFTER_THERMAL"
fi

# Final cleanup
sh "$SCRIPT" recover >/dev/null 2>&1
rm -rf "$LOCK"
if [ -n "$(ls "$STATE_DIR" 2>/dev/null)" ]; then
  bad "leftover state files: $(ls "$STATE_DIR" 2>/dev/null)"
else
  ok "no leftover state files"
fi
log "SUMMARY pass=$PASS fail=$FAIL"
cat "$LOG"
[ "$FAIL" = "0" ]
