#!/system/bin/sh
# Restore values saved by root_boost.sh.
ORIG=/data/local/tmp/heatup_orig.txt
[ -f "$ORIG" ] || { echo "no orig file"; exit 0; }

echo '--- restore CPU ---'
while read -r p gov min max; do
  case "$p" in
    /sys/devices/system/cpu/cpufreq/policy*)
      echo "$max" > "$p/scaling_max_freq" 2>/dev/null
      echo "$min" > "$p/scaling_min_freq" 2>/dev/null
      echo "$gov" > "$p/scaling_governor" 2>/dev/null
      echo "$(basename "$p") gov=$(cat "$p/scaling_governor" 2>/dev/null) min=$(cat "$p/scaling_min_freq" 2>/dev/null) max=$(cat "$p/scaling_max_freq" 2>/dev/null)"
      ;;
  esac
done < "$ORIG"

echo '--- restore GPU ---'
G=/sys/class/kgsl/kgsl-3d0
while read -r tag a b c d e f g; do
  case "$tag" in
    gpu)
      echo "$a" > "$G/min_pwrlevel" 2>/dev/null
      echo "$b" > "$G/max_pwrlevel" 2>/dev/null
      echo "$c" > "$G/force_clk_on" 2>/dev/null
      echo "$d" > "$G/force_bus_on" 2>/dev/null
      echo "$e" > "$G/force_rail_on" 2>/dev/null
      echo "$f" > "$G/force_no_nap" 2>/dev/null
      echo "$g" > "$G/throttling" 2>/dev/null
      ;;
  esac
done < "$ORIG"

echo '--- restore thermal ---'
while read -r tag z mode; do
  case "$tag" in
    zone)
      echo "$mode" > "$z/mode" 2>/dev/null
      ;;
  esac
done < "$ORIG"
start thermal-engine 2>&1 | head -2
start vendor.thermal-hal 2>&1 | head -2

echo '--- restore screen ---'
B=/sys/class/backlight/panel0-backlight
while read -r tag val; do
  case "$tag" in
    backlight)
      echo "$val" > "$B/brightness" 2>/dev/null
      echo "backlight=$(cat $B/brightness 2>/dev/null)"
      ;;
  esac
done < "$ORIG"
echo '--- RESTORED ---'
