#!/system/bin/sh
# Standalone root heater: CPU stress workers + pinned frequencies + thermal off.
# Usage: root_heater.sh [seconds]
DUR=${1:-600}
DIR=$(cd "$(dirname "$0")" && pwd)
STOP=/data/local/tmp/heatup_heater_stop
LOG=/data/local/tmp/heatup_heater.log
rm -f "$STOP"
: > "$LOG"
sh "$DIR/root_boost.sh" >> "$LOG" 2>&1

G=/sys/class/kgsl/kgsl-3d0
P0=/sys/devices/system/cpu/cpufreq/policy0
P6=/sys/devices/system/cpu/cpufreq/policy6
MAX0=$(cat $P0/scaling_available_frequencies 2>/dev/null | tr ' ' '\n' | sort -n | tail -1)
MAX6=$(cat $P6/scaling_available_frequencies 2>/dev/null | tr ' ' '\n' | sort -n | tail -1)

WPS=""
i=0
while [ $i -lt 12 ]; do
  timeout $((DUR + 5)) sh -c 'while :; do :; done' &
  WPS="$WPS $!"
  i=$((i + 1))
done

i=0
while [ $i -lt $DUR ] && [ ! -f "$STOP" ]; do
  for p in /sys/devices/system/cpu/cpufreq/policy*; do
    echo performance > "$p/scaling_governor" 2>/dev/null
    echo "$MAX0" > "$p/scaling_max_freq" 2>/dev/null
    echo "$MAX0" > "$p/scaling_min_freq" 2>/dev/null
  done
  echo "$MAX6" > "$P6/scaling_max_freq" 2>/dev/null
  echo "$MAX6" > "$P6/scaling_min_freq" 2>/dev/null
  echo 0 > "$G/min_pwrlevel" 2>/dev/null
  for f in force_clk_on force_bus_on force_rail_on force_no_nap; do
    echo 1 > "$G/$f" 2>/dev/null
  done
  echo 0 > "$G/throttling" 2>/dev/null
  for z in /sys/class/thermal/thermal_zone*; do
    echo disabled > "$z/mode" 2>/dev/null
  done
  echo 4094 > /sys/class/backlight/panel0-backlight/brightness 2>/dev/null
  P=$(pidof com.lyrnox.heatup 2>/dev/null)
  if [ -n "$P" ]; then
    CG=$(grep '^0::' /proc/$P/cgroup 2>/dev/null | cut -d: -f3)
    if [ -n "$CG" ] && [ -f "/sys/fs/cgroup$CG/cgroup.freeze" ]; then
      echo 0 > "/sys/fs/cgroup$CG/cgroup.freeze" 2>/dev/null
      chmod 444 "/sys/fs/cgroup$CG/cgroup.freeze" 2>/dev/null
      chown root:root "/sys/fs/cgroup$CG/cgroup.freeze" 2>/dev/null
    fi
  fi
  if [ $((i % 10)) -eq 0 ]; then
    echo "t=$i batt=$(cat /sys/class/power_supply/battery/temp 2>/dev/null) cur=$(cat /sys/class/power_supply/battery/current_now 2>/dev/null) cpu0=$(cat /sys/class/thermal/thermal_zone0/temp 2>/dev/null) cpu1=$(cat /sys/class/thermal/thermal_zone24/temp 2>/dev/null) gpu=$(cat $G/gpuclk 2>/dev/null) gpubusy=$(cat $G/gpu_busy_percentage 2>/dev/null) load=$(cut -d' ' -f1-3 /proc/loadavg 2>/dev/null)" >> "$LOG"
  fi
  i=$((i + 1))
  sleep 1
done

touch "$STOP"
kill $WPS 2>/dev/null
echo "heater exit at $i" >> "$LOG"
sh "$DIR/root_restore.sh" >> "$LOG" 2>&1
