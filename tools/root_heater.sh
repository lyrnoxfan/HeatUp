#!/system/bin/sh
# Safe standalone CPU stress helper. It uses the safe performance profile
# (governor only, thermal protection preserved) and restores on exit.
# Usage: root_heater.sh [seconds]
DUR=${1:-600}
DIR=$(cd "$(dirname "$0")" && pwd)
STOP=/data/local/tmp/heatup_heater_stop
LOG=/data/local/tmp/heatup_heater.log
rm -f "$STOP"
: > "$LOG"
sh "$DIR/heatup_root.sh" apply "${2:-}" >> "$LOG" 2>&1

CORES=$(grep -c '^processor' /proc/cpuinfo 2>/dev/null)
[ -n "$CORES" ] && [ "$CORES" -gt 0 ] 2>/dev/null || CORES=4
WORKERS=$((CORES * 2))
WPS=""
i=0
while [ $i -lt $WORKERS ]; do
  timeout $((DUR + 5)) sh -c 'while :; do :; done' &
  WPS="$WPS $!"
  i=$((i + 1))
done

i=0
while [ $i -lt $DUR ] && [ ! -f "$STOP" ]; do
  if [ $((i % 10)) -eq 0 ]; then
    echo "t=$i batt=$(cat /sys/class/power_supply/battery/temp 2>/dev/null) load=$(cut -d' ' -f1-3 /proc/loadavg 2>/dev/null)" >> "$LOG"
  fi
  i=$((i + 1))
  sleep 1
done

touch "$STOP"
kill $WPS 2>/dev/null
echo "heater exit at $i" >> "$LOG"
sh "$DIR/heatup_root.sh" restore >> "$LOG" 2>&1
