#!/system/bin/sh
# Safe wrapper: switch supported CPU/GPU governors to performance and
# optionally prevent ColorOS from freezing the given app pid.
# Thermal protection is left untouched.
DIR=$(cd "$(dirname "$0")" && pwd)
exec sh "$DIR/heatup_root.sh" apply "${1:-}"
