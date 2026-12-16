#!/system/bin/sh
# Root performance/thermal boost for HeatUp. Run as uid 0.
ORIG=/data/local/tmp/heatup_orig.txt
: > "$ORIG"

echo "id=$(id) selinux=$(getenforce)"

echo '--- CPU ---'
for p in /sys/devices/system/cpu/cpufreq/policy*; do
  [ -d "$p" ] || continue
  echo "$p $(cat "$p/scaling_governor" 2>/dev/null) $(cat "$p/scaling_min_freq" 2>/dev/null) $(cat "$p/scaling_max_freq" 2>/dev/null)" >> "$ORIG"
  max=$(cat "$p/cpuinfo_max_freq" 2>/dev/null)
  echo performance > "$p/scaling_governor" 2>/dev/null
  echo "$max" > "$p/scaling_max_freq" 2>/dev/null
  echo "$max" > "$p/scaling_min_freq" 2>/dev/null
  echo "$(basename "$p") gov=$(cat "$p/scaling_governor" 2>/dev/null) min=$(cat "$p/scaling_min_freq" 2>/dev/null) max=$(cat "$p/scaling_max_freq" 2>/dev/null) cur=$(cat "$p/scaling_cur_freq" 2>/dev/null)"
done

echo '--- GPU ---'
G=/sys/class/kgsl/kgsl-3d0
echo "gpu $(cat $G/min_pwrlevel 2>/dev/null) $(cat $G/max_pwrlevel 2>/dev/null) $(cat $G/force_clk_on 2>/dev/null) $(cat $G/force_bus_on 2>/dev/null) $(cat $G/force_rail_on 2>/dev/null) $(cat $G/force_no_nap 2>/dev/null) $(cat $G/throttling 2>/dev/null)" >> "$ORIG"
for f in min_pwrlevel max_pwrlevel; do echo 0 > "$G/$f" 2>/dev/null; done
for f in force_clk_on force_bus_on force_rail_on force_no_nap; do echo 1 > "$G/$f" 2>/dev/null; done
echo 0 > "$G/throttling" 2>/dev/null
echo "gpuclk=$(cat $G/gpuclk 2>/dev/null) min_pwr=$(cat $G/min_pwrlevel 2>/dev/null) max_pwr=$(cat $G/max_pwrlevel 2>/dev/null) force_clk=$(cat $G/force_clk_on 2>/dev/null)"

echo '--- THERMAL ---'
for z in /sys/class/thermal/thermal_zone*; do
  [ -f "$z/mode" ] || continue
  echo "zone $z $(cat "$z/mode" 2>/dev/null)" >> "$ORIG"
done
stop thermal-engine 2>&1 | head -2
stop vendor.thermal-hal 2>&1 | head -2
n=0
for z in /sys/class/thermal/thermal_zone*; do
  [ -f "$z/mode" ] || continue
  if echo disabled > "$z/mode" 2>/dev/null; then n=$((n + 1)); fi
done
echo "zones_disabled=$n"
for c in /sys/class/thermal/cooling_device*; do echo 0 > "$c/cur_state" 2>/dev/null; done

echo '--- SCREEN ---'
B=/sys/class/backlight/panel0-backlight
echo "backlight $(cat $B/brightness 2>/dev/null)" >> "$ORIG"
echo 4094 > "$B/brightness" 2>&1
echo "backlight=$(cat $B/brightness 2>/dev/null)"
svc power stayon true 2>&1 | head -1

echo '--- DONE ---'
