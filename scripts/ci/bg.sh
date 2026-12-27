#!/usr/bin/env bash
# Run a command in the background so it overlaps a job's next slow step instead of running before it.
#
#   scripts/ci/bg.sh start <name> <command...>   # returns at once
#   scripts/ci/bg.sh wait <name>                 # blocks, prints the log, exits with the command's code
#
# A background process outlives its step on GitHub-hosted runners (orphans are reaped at job end),
# which is what makes the split across steps work. `wait` without `start` fails rather than hanging.
# A start that is never waited for can fail unseen: only for work a later step repeats if it is missing.
set -euo pipefail

action="${1:-}"
name="${2:-}"
[ -n "$name" ] || { echo "usage: $0 start <name> <command...> | wait <name>" >&2; exit 2; }

base="${RUNNER_TEMP:-/tmp}/$name"

case "$action" in
  start)
    shift 2
    [ "$#" -gt 0 ] || { echo "::error::bg.sh start $name: no command"; exit 2; }
    rm -f "$base.rc"
    touch "$base.started"
    nohup bash -c 'base=$1; shift; "$@" >"$base.log" 2>&1; echo $? >"$base.rc"' bg "$base" "$@" >/dev/null 2>&1 &
    echo "$name started in the background (pid $!)"
    ;;
  wait)
    [ -f "$base.started" ] || { echo "::error::bg.sh wait $name called without start"; exit 2; }
    while [ ! -s "$base.rc" ]; do sleep 1; done
    cat "$base.log"
    code="$(cat "$base.rc")"
    [ "$code" -eq 0 ] || echo "::error::background $name failed (exit $code)"
    exit "$code"
    ;;
  *)
    echo "usage: $0 start <name> <command...> | wait <name>" >&2
    exit 2
    ;;
esac
