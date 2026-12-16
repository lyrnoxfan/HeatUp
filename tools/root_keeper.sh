#!/system/bin/sh
# Keep the safe performance profile and optional ColorOS unfreeze active while
# the HeatUp engine threads are alive. Restores on exit. No thermal changes.
STOP=/data/local/tmp/heatup_keeper_stop
LOG=/data/local/tmp/heatup_keeper.log
DIR=$(cd "$(dirname "$0")" && pwd)
rm -f "$STOP"
: > "$LOG"
P=$(pidof com.lyrnox.heatup 2>/dev/null)
sh "$DIR/heatup_root.sh" apply "$P" >> "$LOG" 2>&1
i=0
while [ $i -lt 600 ] && [ ! -f "$STOP" ]; do
  P=$(pidof com.lyrnox.heatup 2>/dev/null)
  if [ -z "$P" ]; then echo "app gone at $i" >> "$LOG"; break; fi
  if ! grep -q HeatCpu /proc/$P/task/*/comm 2>/dev/null; then
    echo "engine stopped at $i" >> "$LOG"
    break
  fi
  if [ $((i % 30)) -eq 0 ]; then
    echo "i=$i batt=$(cat /sys/class/power_supply/battery/temp 2>/dev/null) load=$(cut -d' ' -f1 /proc/loadavg 2>/dev/null)" >> "$LOG"
  fi
  i=$((i + 1))
  sleep 1
done
echo "keeper exit at $i" >> "$LOG"
sh "$DIR/heatup_root.sh" restore >> "$LOG" 2>&1
