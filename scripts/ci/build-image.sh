#!/usr/bin/env bash
# Build tiny-ledger:local with the buildpack and save it, compressed, for the jobs that scan or run it.
#
#   scripts/ci/build-image.sh image.tar.zst
set -euo pipefail

out="${1:?usage: $0 <archive>}"

# Overlap the builder and run-image pulls with the compile. A failed pull is not an error here: the build
# pulls whatever is missing. The digests are pom.xml's.
images=$(sed -nE 's/^ *<(builder|runImage)>([^<]+)<.*/\2/p' pom.xml)
[ "$(wc -w <<<"$images")" -eq 2 ] || { echo "::error::expected a builder and a run image in pom.xml, found: $images"; exit 1; }
for image in $images; do docker pull -q "$image" & done

# Full plugin coordinates, not the `spring-boot:` prefix: resolving the prefix downloads group
# metadata from Maven Central, and when that fetch flakes the build dies with "No plugin found for
# prefix 'spring-boot'" (seen on CI, 2026-12-22). The version comes from the Boot parent.
# `maven.test.skip`, not `skipTests`: the latter still compiles the tests, which the image never holds.
./mvnw -q org.springframework.boot:spring-boot-maven-plugin:build-image -Dmaven.test.skip=true

docker save tiny-ledger:local | zstd -T0 -1 -q -f -o "$out"
ls -l "$out"
