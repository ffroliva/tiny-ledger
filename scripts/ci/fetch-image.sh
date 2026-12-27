#!/usr/bin/env bash
# Wait for this run's `image` job and take over the image it built; exit 1 if that job did not succeed.
#
#   scripts/ci/fetch-image.sh              # load tiny-ledger:local into Docker
#   scripts/ci/fetch-image.sh image.tar    # write the archive there instead, for `kind load`
#
# Needs GH_TOKEN with `actions: read`. The API rather than actions/download-artifact, because an action
# cannot run in the background of another step.
set -euo pipefail

"$(dirname "$0")/wait-for-jobs.sh" image

# The newest: a re-run of the workflow leaves the earlier attempt's artifact behind.
id=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID/artifacts?name=image" \
  --jq '.artifacts | sort_by(.created_at) | last | .id // empty')
[ -n "$id" ] || { echo "::error::the image job succeeded but this run has no artifact named image"; exit 1; }

zip="${RUNNER_TEMP:-/tmp}/image.zip"
gh api "repos/$GITHUB_REPOSITORY/actions/artifacts/$id/zip" > "$zip"
if [ "$#" -gt 0 ]; then
  unzip -p "$zip" | zstd -dc > "$1"
else
  unzip -p "$zip" | zstd -dc | docker load
fi
rm -f "$zip"
