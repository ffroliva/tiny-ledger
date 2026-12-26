#!/usr/bin/env bash
# Run the buildpack image build in the background so it overlaps a job's other slow setup
# (compose stack, kind cluster, the Compose-image Trivy scan) instead of running before it.
# Measured on run 41498130960: each of security/zap/e2e/k8s-kind spent 1m30-1m55 on this build,
# serially, in front of 1m-1m30 of setup that never needed the image.
#
#   scripts/ci/build-image-bg.sh start   # returns at once
#   scripts/ci/build-image-bg.sh wait    # blocks, prints the build log, exits with the build's code
set -euo pipefail

bg="$(dirname "$0")/bg.sh"

case "${1:-}" in
  start)
    # Overlap the builder and run-image pulls with the compile. Never joined: the build pulls whatever
    # is still missing. The digests are pom.xml's.
    images=$(sed -nE 's/^ *<(builder|runImage)>([^<]+)<.*/\2/p' pom.xml)
    [ "$(wc -w <<<"$images")" -eq 2 ] || { echo "::error::expected a builder and a run image in pom.xml, found: $images"; exit 1; }
    # shellcheck disable=SC2086
    "$bg" start pull-buildpack bash -c 'for i; do docker pull -q "$i" & done; wait' pull $images
    # Full plugin coordinates, not the `spring-boot:` prefix: resolving the prefix downloads group
    # metadata from Maven Central, and when that fetch flakes the build dies with "No plugin found for
    # prefix 'spring-boot'" (seen on CI, 2026-12-22). The version comes from the Boot parent.
    # `maven.test.skip`, not `skipTests`: the latter still compiles the tests, which the image never holds.
    exec "$bg" start build-image bash -o pipefail -c './mvnw -B -ntp org.springframework.boot:spring-boot-maven-plugin:build-image -Dmaven.test.skip=true 2>&1 | while IFS= read -r l; do printf "%(%T)T %s\n" -1 "$l"; done'
    ;;
  wait)
    exec "$bg" wait build-image
    ;;
  *)
    echo "usage: $0 start|wait" >&2
    exit 2
    ;;
esac
