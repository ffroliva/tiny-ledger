#!/usr/bin/env bash
# Block until the named jobs of this workflow run have succeeded; exit 1 as soon as one ends otherwise.
#
#   scripts/ci/wait-for-jobs.sh unit integration    # needs GH_TOKEN with `actions: read`
#
# `needs:` says the same thing, but starts the waiting job only afterwards: the runner's queue, the
# checkout, the JDK and the caches then run in front of the work instead of beside the jobs waited for.
# The calling job's `timeout-minutes` bounds the wait.
#
# GITHUB_TOKEN allows 1,000 API requests an hour for the whole repository, so a job younger than a minute
# is asked about every 20 s: no job waited for has ended that early. The last line counts the requests.
set -euo pipefail

[ "$#" -gt 0 ] || { echo "usage: $0 <job>..." >&2; exit 2; }

requests=0
errors=0
while :; do
  requests=$((requests + 1))
  # The latest attempt; a job carried over from an earlier attempt keeps its conclusion there.
  if jobs=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID/jobs?per_page=100" --jq \
    '.jobs[] | "\(.name) \(.conclusion // "running") \(((now - ((.started_at // .created_at) | fromdateiso8601)) | floor))"'); then
    errors=0
    pending=0
    pause=4
    for name in "$@"; do
      read -r state age <<<"$(printf '%s\n' "$jobs" | awk -v n="$name" '$1 == n { print $2, $3 }')" || true
      case "$state" in
        success) ;;
        running)
          pending=1
          [ "$age" -ge 60 ] || pause=20
          ;;
        "") echo "::error::this run has no job named $name"; exit 1 ;;
        *) echo "::error::job $name ended as $state"; exit 1 ;;
      esac
    done
    [ "$pending" -eq 1 ] || { echo "succeeded: $* ($requests API requests)"; exit 0; }
  else
    # A failed request says nothing about the jobs, but a used-up rate limit does not come back in time.
    errors=$((errors + 1))
    [ "$errors" -lt 5 ] || { echo "::error::the GitHub API failed 5 times in a row; the state of '$*' is unknown"; exit 1; }
    pause=$((errors * 5))
  fi
  sleep "$pause"
done
