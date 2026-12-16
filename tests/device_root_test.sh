#!/system/bin/sh
# Device-side safety test for tools/heatup_root.sh (run as root).
DIR=$(cd "$(dirname "$0")" && pwd)
LOG=/data/local/tmp/heatup_root_test.log
: > "$LOG"
APP_PID=$(pidof com.lyrnox.heatup 2>/dev/null)
echo "app_pid=$APP_PID" >> "$LOG"

snapshot() {
  tag=$1
  for p in /sys/devices/system/cpu/cpufreq/policy*; do
    [ -d "$p" ] || continue
    echo "$tag cpu $(basename "$p") gov=$(cat "$p/scaling_governor" 2>/dev/null)" >> "$LOG"
  done
  echo "$tag thermal=$(getprop init.svc.thermal-engine) hal=$(getprop init.svc.vendor.thermal-hal)" >> "$LOG"
  echo "$tag zone0_mode=$(cat /sys/class/thermal/thermal_zone0/mode 2>/dev/null) zone24_mode=$(cat /sys/class/thermal/thermal_zone24/mode 2>/dev/null)" >> "$LOG"
  echo "$tag cool0=$(cat /sys/class/thermal/cooling_device0/cur_state 2>/dev/null) kgsl_throttling=$(cat /sys/class/kgsl/kgsl-3d0/throttling 2>/dev/null)" >> "$LOG"
  if [ -n "$APP_PID" ] && [ -d "/proc/$APP_PID" ]; then
    cg=$(grep '^0::' "/proc/$APP_PID/cgroup" 2>/dev/null | cut -d: -f3)
    if [ -n "$cg" ] && [ -f "/sys/fs/cgroup$cg/cgroup.freeze" ]; then
      echo "$tag cgroup=$(stat -c '%u:%g:%a' "/sys/fs/cgroup$cg/cgroup.freeze" 2>/dev/null) freeze=$(cat "/sys/fs/cgroup$cg/cgroup.freeze" 2>/dev/null)" >> "$LOG"
    fi
  fi
}

snapshot BEFORE
sh "$DIR/heatup_root.sh" apply "$APP_PID" >> "$LOG" 2>&1
echo "--- after apply #1 ---" >> "$LOG"
snapshot APPLY1
sh "$DIR/heatup_root.sh" status >> "$LOG" 2>&1
sh "$DIR/heatup_root.sh" apply "$APP_PID" >> "$LOG" 2>&1
echo "--- after apply #2 (state pollution check) ---" >> "$LOG"
echo "state_files=$(ls /data/local/tmp/heatup_root_states 2>/dev/null | grep -c 'state_.*\.env$')" >> "$LOG"
sh "$DIR/heatup_root.sh" restore >> "$LOG" 2>&1
echo "--- after restore ---" >> "$LOG"
snapshot RESTORED
echo "after_restore_state_files=$(ls /data/local/tmp/heatup_root_states 2>/dev/null | grep -c 'state_.*\.env$') pointer=$([ -f /data/local/tmp/heatup_root_current ] && echo yes || echo no)" >> "$LOG"
# crash-recovery path: apply, then call recover instead of restore
sh "$DIR/heatup_root.sh" apply "$APP_PID" >> "$LOG" 2>&1
sh "$DIR/heatup_root.sh" recover >> "$LOG" 2>&1
echo "--- after recover ---" >> "$LOG"
snapshot RECOVERED
echo "after_recover_state_files=$(ls /data/local/tmp/heatup_root_states 2>/dev/null | grep -c 'state_.*\.env$') pointer=$([ -f /data/local/tmp/heatup_root_current ] && echo yes || echo no)" >> "$LOG"
cat "$LOG"
