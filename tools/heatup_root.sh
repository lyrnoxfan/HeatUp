#!/system/bin/sh
# Safe HeatUp root performance profile controller.
# Only switches supported governors to "performance" and optionally prevents
# ColorOS from freezing the app cgroup. It NEVER touches thermal zones,
# cooling devices, thermal-engine, GPU throttling or min/max frequency limits.
STATE_DIR=/data/local/tmp/heatup_root_states
POINTER=/data/local/tmp/heatup_root_current
LOCK=/data/local/tmp/heatup_root.lock

die() { echo "ERROR: $*" >&2; exit 2; }
is_root() { [ "$(id -u 2>/dev/null)" = "0" ]; }

release_lock() { rm -rf "$LOCK" 2>/dev/null; }
trap 'release_lock' 0 1 2 15

acquire_lock() {
  if mkdir "$LOCK" 2>/dev/null; then
    echo $$ > "$LOCK/pid"
    return 0
  fi
  old=$(cat "$LOCK/pid" 2>/dev/null)
  if [ -n "$old" ] && ! kill -0 "$old" 2>/dev/null; then
    rm -rf "$LOCK"
    if mkdir "$LOCK" 2>/dev/null; then
      echo $$ > "$LOCK/pid"
      return 0
    fi
  fi
  return 1
}

has_perf_gov() {
  dir=$(dirname "$1")
  govs=""
  for cand in "$dir/available_governors" "$dir/scaling_available_governors"; do
    if [ -r "$cand" ]; then
      govs=$(cat "$cand" 2>/dev/null)
      break
    fi
  done
  [ -n "$govs" ] || return 1
  case " $govs " in
    *" performance "*) return 0 ;;
    *) return 1 ;;
  esac
}

restore_file() {
  state=$1
  [ -f "$state" ] || return 0
  while IFS='|' read -r kind path a b c; do
    case "$kind" in
      cpu|gpu)
        if [ -n "$path" ] && [ -w "$path" ] && [ -n "$a" ]; then
          echo "$a" > "$path" 2>/dev/null || true
        fi
        ;;
      cgroup)
        if [ -n "$path" ] && [ -f "$path" ]; then
          echo 0 > "$path" 2>/dev/null || true
          if [ -n "$a" ] && [ -n "$b" ] && [ -n "$c" ]; then
            chown "$a:$b" "$path" 2>/dev/null || true
            chmod "$c" "$path" 2>/dev/null || true
          fi
        fi
        ;;
    esac
  done < "$state"
  rm -f "$state"
}

restore_current() {
  if [ -f "$POINTER" ]; then
    state=$(cat "$POINTER" 2>/dev/null)
    if [ -n "$state" ] && [ -f "$state" ]; then
      restore_file "$state"
    fi
    rm -f "$POINTER"
  fi
}

recover_all() {
  if [ -f "$POINTER" ]; then
    restore_current
  fi
  if [ -d "$STATE_DIR" ]; then
    for f in "$STATE_DIR"/state_*.env; do
      [ -f "$f" ] || continue
      restore_file "$f"
    done
  fi
  rm -f "$POINTER"
}

try_gov() {
  kind=$1
  govfile=$2
  tmp=$3
  [ -w "$govfile" ] || return 0
  has_perf_gov "$govfile" || return 0
  old=$(cat "$govfile" 2>/dev/null)
  [ -n "$old" ] || return 0
  [ "$old" = "performance" ] && return 0
  if echo performance > "$govfile" 2>/dev/null; then
    echo "$kind|$govfile|$old" >> "$tmp"
    echo 1
  fi
}

apply_profile() {
  app_pid=$1
  is_root || die "not root"
  acquire_lock || die "another root operation is running"
  recover_all
  mkdir -p "$STATE_DIR" || die "cannot create state dir"
  chmod 700 "$STATE_DIR" 2>/dev/null || true
  ts=$(date +%s 2>/dev/null || echo 0)
  state="$STATE_DIR/state_${ts}_$$.env"
  tmp="$state.tmp"
  : > "$tmp" || die "cannot write state file"

  cpu_count=0
  for p in /sys/devices/system/cpu/cpufreq/policy*; do
    [ -d "$p" ] || continue
    r=$(try_gov cpu "$p/scaling_governor" "$tmp")
    [ "$r" = "1" ] && cpu_count=$((cpu_count + 1))
  done

  gpu_count=0
  for d in /sys/class/devfreq/*; do
    [ -d "$d" ] || continue
    name=$(basename "$d" | tr 'A-Z' 'a-z')
    case "$name" in
      *gpu*|*kgsl*|*mali*|*adreno*) ;;
      *) continue ;;
    esac
    r=$(try_gov gpu "$d/governor" "$tmp")
    [ "$r" = "1" ] && gpu_count=$((gpu_count + 1))
  done
  for govfile in /sys/class/kgsl/kgsl-3d0/devfreq/governor /sys/kernel/gpu/governor; do
    if [ -w "$govfile" ]; then
      r=$(try_gov gpu "$govfile" "$tmp")
      [ "$r" = "1" ] && gpu_count=$((gpu_count + 1))
    fi
  done

  cg_count=0
  if [ -n "$app_pid" ] && [ -d "/proc/$app_pid" ]; then
    cgpath=$(grep '^0::' "/proc/$app_pid/cgroup" 2>/dev/null | cut -d: -f3)
    if [ -n "$cgpath" ]; then
      freeze="/sys/fs/cgroup$cgpath/cgroup.freeze"
      if [ -f "$freeze" ]; then
        owner=$(stat -c '%u' "$freeze" 2>/dev/null)
        group=$(stat -c '%g' "$freeze" 2>/dev/null)
        mode=$(stat -c '%a' "$freeze" 2>/dev/null)
        if [ -n "$owner" ] && [ -n "$group" ] && [ -n "$mode" ]; then
          echo 0 > "$freeze" 2>/dev/null || true
          if chown 0:0 "$freeze" 2>/dev/null && chmod 444 "$freeze" 2>/dev/null; then
            echo "cgroup|$freeze|$owner|$group|$mode" >> "$tmp"
            cg_count=1
          fi
        fi
      fi
    fi
  fi

  if [ ! -s "$tmp" ]; then
    rm -f "$tmp"
    echo "NO_CHANGES"
    return 0
  fi
  mv "$tmp" "$state" || die "cannot save state"
  printf '%s\n' "$state" > "$POINTER"
  echo "STATE_FILE=$state"
  echo "APPLIED cpu=$cpu_count gpu=$gpu_count cgroup=$cg_count"
}

case "$1" in
  apply)
    apply_profile "$2"
    ;;
  restore)
    is_root || die "not root"
    acquire_lock || die "another root operation is running"
    restore_current
    echo "RESTORED"
    ;;
  recover)
    is_root || die "not root"
    acquire_lock || die "another root operation is running"
    recover_all
    echo "RECOVERED"
    ;;
  status)
    if [ -f "$POINTER" ]; then
      state=$(cat "$POINTER" 2>/dev/null)
      echo "POINTER=$POINTER"
      echo "STATE_FILE=$state"
      [ -f "$state" ] && cat "$state"
    else
      echo "NO_ACTIVE_STATE"
    fi
    ;;
  *)
    echo "usage: $0 apply [app_pid] | restore | recover | status" >&2
    exit 1
    ;;
esac
