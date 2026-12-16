#!/system/bin/sh
# Restore the state saved by heatup_root.sh apply.
DIR=$(cd "$(dirname "$0")" && pwd)
exec sh "$DIR/heatup_root.sh" restore
