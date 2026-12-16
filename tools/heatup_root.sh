#!/system/bin/sh
# Safe HeatUp root performance profile controller (v2.1.0).
# Only switches supported CPU/GPU governors to "performance" and optionally
# unfreezes the app cgroup. It NEVER touches thermal zones, cooling devices,
# thermal-engine, thermal-hal, GPU throttling or min/max frequency limits.
SCRIPT_VERSION=2.1.0
STATE_DIR=/data/local/tmp/heatup_root_states
POINTER=/data/local/tmp/heatup_root_current
LOCK=/data/local/tmp/heatup_root.lock
LOCK_HELD=0
umask 077

log() { echo "$*"; }
err() { echo "ERROR: $*" >&2; }
die() { err "$*"; exit 2; }
is_root() { [ "$(id -u 2>/dev/null)" = "0" ]; }

release_lock() {
  if [ "$LOCK_HELD" = "1" ]; then
    owner=$(tr -dc '0-9' < "$LOCK/pid" 2>/dev/null)
    if [ "$owner" = "$$" ]; then
      rm -rf "$LOCK" 2>/dev/null
    fi
    LOCK_HELD=0
  fi
}
trap 'release_lock' 0
trap 'release_lock; exit 130' 1 2 15

lock_pid() { tr -dc '0-9' < "$LOCK/pid" 2>/dev/null; }

lock_is_stale() {
  old=$(lock_pid)
  [ -n "$old" ] || return 0
  if ! kill -0 "$old" 2>/dev/null; then
    return 0
  fi
  if [ -r "/proc/$old/cmdline" ]; then
    cmd=$(tr '\0' ' ' < "/proc/$old/cmdline" 2>/dev/null)
    case "$cmd" in
      *heatup_root.sh*) ;;
      *) return 0 ;;
    esac
  else
    return 0
  fi
  ts=$(tr -dc '0-9' < "$LOCK/ts" 2>/dev/null)
  now=$(date +%s 2>/dev/null || echo 0)
  if [ -n "$ts" ] && [ -n "$now" ] && [ "$now" -gt 0 ] 2>/dev/null; then
    age=$((now - ts))
    if [ "$age" -gt 180 ]; then
      return 0
    fi
  fi
  return 1
}

acquire_lock() {
  if mkdir "$LOCK" 2>/dev/null; then
    echo "$$" > "$LOCK/pid"
    date +%s > "$LOCK/ts" 2>/dev/null || true
    LOCK_HELD=1
    return 0
  fi
  old=$(lock_pid)
  if lock_is_stale; then
    stale="$LOCK.stale.$$"
    if mv "$LOCK" "$stale" 2>/dev/null; then
      moved=$(tr -dc '0-9' < "$stale/pid" 2>/dev/null)
      if [ -n "$old" ] && [ "$moved" != "$old" ]; then
        # Another process acquired a fresh lock between the check and move.
        if rmdir "$LOCK" 2>/dev/null; then
          mv "$stale" "$LOCK" 2>/dev/null
        else
          rm -rf "$stale" 2>/dev/null
        fi
        return 1
      fi
      rm -rf "$stale" 2>/dev/null
      if mkdir "$LOCK" 2>/dev/null; then
        echo "$$" > "$LOCK/pid"
        date +%s > "$LOCK/ts" 2>/dev/null || true
        LOCK_HELD=1
        return 0
      fi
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

valid_uint() {
  case "$1" in
    ''|*[!0-9]*) return 1 ;;
    *) return 0 ;;
  esac
}

valid_mode() {
  case "$1" in
    ''|*[!0-7]*) return 1 ;;
    *) return 0 ;;
  esac
}

valid_gov() {
  case "$1" in
    ''|*[!a-zA-Z0-9_-]*) return 1 ;;
    *) return 0 ;;
  esac
}

valid_path() {
  path=$1
  kind=$2
  case "$path" in
    *..*|*" "*|*"	"*) return 1 ;;
  esac
  case "$kind" in
    cpu)
      case "$path" in
        /sys/devices/system/cpu/cpufreq/policy*/scaling_governor) return 0 ;;
        *) return 1 ;;
      esac
      ;;
    gpu)
      case "$path" in
        /sys/class/devfreq/*/governor|/sys/class/kgsl/kgsl-3d0/devfreq/governor|/sys/kernel/gpu/governor) return 0 ;;
        *) return 1 ;;
      esac
      ;;
    cgroup)
      case "$path" in
        /sys/fs/cgroup/*/cgroup.freeze) return 0 ;;
        *) return 1 ;;
      esac
      ;;
    *) return 1 ;;
  esac
}

# Restores every valid line in a state file. Returns non-zero if the file is
# corrupt or any restore write/verify fails; the caller must then keep the file.
restore_file() {
  state=$1
  [ -f "$state" ] || return 0
  fail=0
  lines=0
  while IFS= read -r line || [ -n "$line" ]; do
    line=$(printf '%s' "$line" | tr -d '\r')
    [ -n "$line" ] || continue
    lines=$((lines + 1))
    kind=$(printf '%s' "$line" | cut -d'|' -f1)
    path=$(printf '%s' "$line" | cut -d'|' -f2)
    a=$(printf '%s' "$line" | cut -d'|' -f3)
    b=$(printf '%s' "$line" | cut -d'|' -f4)
    c=$(printf '%s' "$line" | cut -d'|' -f5)
    case "$kind" in
      cpu|gpu)
        if ! valid_path "$path" "$kind" || ! valid_gov "$a"; then
          err "corrupt state line in $state: $line"
          fail=1
          continue
        fi
        if [ ! -e "$path" ]; then
          log "WARN skip missing $path"
          continue
        fi
        if [ ! -w "$path" ]; then
          err "cannot write $path"
          fail=1
          continue
        fi
        cur=$(cat "$path" 2>/dev/null | tr -d '\r\n')
        if [ "$cur" = "$a" ]; then
          continue
        fi
        if echo "$a" > "$path" 2>/dev/null; then
          back=$(cat "$path" 2>/dev/null | tr -d '\r\n')
          if [ "$back" != "$a" ]; then
            err "restore verify failed $path got=$back want=$a"
            fail=1
          fi
        else
          err "write failed $path"
          fail=1
        fi
        ;;
      cgroup)
        if ! valid_path "$path" cgroup || ! valid_uint "$a" || ! valid_uint "$b" || ! valid_mode "$c"; then
          err "corrupt state line in $state: $line"
          fail=1
          continue
        fi
        if [ ! -e "$path" ]; then
          log "WARN skip missing $path"
          continue
        fi
        ok=1
        if [ -w "$path" ]; then
          echo 0 > "$path" 2>/dev/null || ok=0
        else
          ok=0
        fi
        chown "$a:$b" "$path" 2>/dev/null || ok=0
        chmod "$c" "$path" 2>/dev/null || ok=0
        got_owner=$(stat -c '%u' "$path" 2>/dev/null)
        got_group=$(stat -c '%g' "$path" 2>/dev/null)
        got_mode=$(stat -c '%a' "$path" 2>/dev/null)
        got_freeze=$(cat "$path" 2>/dev/null | tr -d '\r\n')
        if [ "$got_owner" != "$a" ] || [ "$got_group" != "$b" ] \
            || [ "$got_mode" != "$c" ] || [ "$got_freeze" != "0" ]; then
          err "cgroup restore verify failed $path owner=$got_owner/$a group=$got_group/$b mode=$got_mode/$c freeze=$got_freeze"
          fail=1
        fi
        ;;
      *)
        err "corrupt state kind in $state: $line"
        fail=1
        ;;
    esac
  done < "$state"
  if [ "$lines" -eq 0 ]; then
    err "empty state file $state"
    fail=1
  fi
  return "$fail"
}

recover_all() {
  failures=0
  ptr_state=""
  if [ -f "$POINTER" ]; then
    ptr_state=$(tr -d '\r\n' < "$POINTER" 2>/dev/null)
    case "$ptr_state" in
      "$STATE_DIR"/state_*.env) ;;
      *)
        err "invalid pointer content: $ptr_state"
        ptr_state=""
        rm -f "$POINTER"
        ;;
    esac
    if [ -n "$ptr_state" ] && [ ! -f "$ptr_state" ]; then
      log "WARN pointer state missing: $ptr_state"
      rm -f "$POINTER"
      ptr_state=""
    fi
  fi
  if [ -d "$STATE_DIR" ]; then
    for t in "$STATE_DIR"/state_*.env.tmp; do
      [ -f "$t" ] && rm -f "$t"
    done
    for f in "$STATE_DIR"/state_*.env; do
      [ -f "$f" ] || continue
      if restore_file "$f"; then
        rm -f "$f"
        if [ "$f" = "$ptr_state" ]; then
          rm -f "$POINTER"
        fi
      else
        err "restore failed, kept state: $f"
        failures=$((failures + 1))
      fi
    done
  fi
  if [ -f "$POINTER" ]; then
    p=$(tr -d '\r\n' < "$POINTER" 2>/dev/null)
    if [ -z "$p" ] || [ ! -f "$p" ]; then
      rm -f "$POINTER"
    fi
  fi
  [ "$failures" -eq 0 ]
}

try_gov() {
  kind=$1
  govfile=$2
  tmp=$3
  [ -w "$govfile" ] || return 0
  has_perf_gov "$govfile" || return 0
  old=$(cat "$govfile" 2>/dev/null | tr -d '\r\n')
  valid_gov "$old" || return 0
  [ "$old" = "performance" ] && return 0
  # Record before writing so a crash cannot lose the original value.
  printf '%s|%s|%s\n' "$kind" "$govfile" "$old" >> "$tmp"
  if echo performance > "$govfile" 2>/dev/null; then
    back=$(cat "$govfile" 2>/dev/null | tr -d '\r\n')
    if [ "$back" = "performance" ]; then
      echo 1
      return 0
    fi
  fi
  echo "WARN failed to set performance on $govfile" >&2
  echo "$old" > "$govfile" 2>/dev/null || true
  return 0
}

apply_profile() {
  app_pid=$1
  case "$app_pid" in
    ''|*[!0-9]*) app_pid="" ;;
  esac
  is_root || die "not root"
  acquire_lock || die "another root operation is running"
  if ! recover_all; then
    die "previous state recovery failed; refusing to overwrite state"
  fi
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
    cgpath=$(grep '^0::' "/proc/$app_pid/cgroup" 2>/dev/null | cut -d: -f3 | tr -d '\r\n')
    case "$cgpath" in
      /?*) ;;
      *) cgpath="" ;;
    esac
    if [ -n "$cgpath" ]; then
      freeze="/sys/fs/cgroup$cgpath/cgroup.freeze"
      if [ -f "$freeze" ]; then
        owner=$(stat -c '%u' "$freeze" 2>/dev/null)
        group=$(stat -c '%g' "$freeze" 2>/dev/null)
        mode=$(stat -c '%a' "$freeze" 2>/dev/null)
        if valid_uint "$owner" && valid_uint "$group" && valid_mode "$mode"; then
          # Record before modifying so a partial failure is always recoverable.
          printf 'cgroup|%s|%s|%s|%s\n' "$freeze" "$owner" "$group" "$mode" >> "$tmp"
          if echo 0 > "$freeze" 2>/dev/null \
              && chown 0:0 "$freeze" 2>/dev/null \
              && chmod 444 "$freeze" 2>/dev/null; then
            got=$(stat -c '%u:%g:%a' "$freeze" 2>/dev/null)
            gotf=$(cat "$freeze" 2>/dev/null | tr -d '\r\n')
            if [ "$got" = "0:0:444" ] && [ "$gotf" = "0" ]; then
              cg_count=1
            else
              echo "WARN cgroup state verify failed: $got freeze=$gotf" >&2
            fi
          else
            echo "WARN cgroup unfreeze failed on $freeze" >&2
          fi
        fi
      fi
    fi
  fi

  if [ ! -s "$tmp" ]; then
    rm -f "$tmp"
    log "VERSION=$SCRIPT_VERSION"
    log "ACTION=apply"
    log "RESULT=OK"
    log "NO_CHANGES"
    return 0
  fi
  chmod 600 "$tmp" 2>/dev/null || true
  mv "$tmp" "$state" || {
    rm -f "$tmp"
    die "cannot save state"
  }
  ptr_tmp="$POINTER.tmp.$$"
  if printf '%s\n' "$state" > "$ptr_tmp" 2>/dev/null && mv "$ptr_tmp" "$POINTER" 2>/dev/null; then
    log "VERSION=$SCRIPT_VERSION"
    log "ACTION=apply"
    log "STATE_FILE=$state"
    log "APPLIED cpu=$cpu_count gpu=$gpu_count cgroup=$cg_count"
    log "RESULT=OK"
  else
    rm -f "$ptr_tmp"
    err "cannot update pointer; state kept at $state"
    exit 3
  fi
}

case "$1" in
  apply)
    apply_profile "${2:-}"
    ;;
  restore|recover)
    is_root || die "not root"
    acquire_lock || die "another root operation is running"
    if recover_all; then
      log "VERSION=$SCRIPT_VERSION"
      if [ "$1" = "restore" ]; then
        log "ACTION=restore"
        log "RESTORED"
      else
        log "ACTION=recover"
        log "RECOVERED"
      fi
      log "RESULT=OK"
    else
      err "restore failed; state files kept for retry"
      log "RESULT=FAIL"
      exit 3
    fi
    ;;
  status)
    log "VERSION=$SCRIPT_VERSION"
    if [ -d "$LOCK" ]; then
      log "LOCK_HELD pid=$(lock_pid)"
    else
      log "LOCK_FREE"
    fi
    if [ -f "$POINTER" ]; then
      state=$(tr -d '\r\n' < "$POINTER" 2>/dev/null)
      log "POINTER=$POINTER"
      log "STATE_FILE=$state"
      if [ -n "$state" ] && [ -f "$state" ]; then
        cat "$state"
      else
        log "POINTER_STATE_MISSING"
      fi
    else
      log "NO_ACTIVE_STATE"
    fi
    if [ -d "$STATE_DIR" ]; then
      count=0
      for f in "$STATE_DIR"/state_*.env; do
        [ -f "$f" ] && count=$((count + 1))
      done
      log "PENDING_STATE_FILES=$count"
    fi
    ;;
  *)
    echo "usage: $0 apply [app_pid] | restore | recover | status" >&2
    exit 1
    ;;
esac
