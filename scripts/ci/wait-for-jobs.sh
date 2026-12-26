#!/usr/bin/env bash
# Block until the named jobs of this workflow run have succeeded; exit 1 as soon as one ends otherwise.
#
#   scripts/ci/wait-for-jobs.sh unit integration    # needs GH_TOKEN with `actions: read`
#
# `needs:` says the same thing, but starts the waiting job only afterwards: the runner's queue, the
# checkout, the JDK and the caches then run in front of the work instead of beside the jobs waited for.
# The calling job's `timeout-minutes` bounds the wait.
set -euo pipefail

[ "$#" -gt 0 ] || { echo "usage: $0 <job>..." >&2; exit 2; }

while :; do
  # The latest attempt; a job carried over from an earlier attempt keeps its conclusion there. A failed
  # request is retried: it says nothing about the jobs.
  if jobs=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID/jobs?per_page=100" \
    --jq '.jobs[] | "\(.name) \(.conclusion // "running")"'); then
    pending=0
    for name in "$@"; do
      state=$(printf '%s\n' "$jobs" | awk -v n="$name" '$1 == n { print $2 }')
      case "$state" in
        success) ;;
        running) pending=1 ;;
        "") echo "::error::this run has no job named $name"; exit 1 ;;
        *) echo "::error::job $name ended as $state"; exit 1 ;;
      esac
    done
    [ "$pending" -eq 1 ] || { echo "succeeded: $*"; exit 0; }
  fi
  sleep 5
done
