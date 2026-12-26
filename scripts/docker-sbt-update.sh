#!/usr/bin/env bash
# The backend image's builder-stage dependency resolution, bounded and retried (HEL-2142). Replaces the Dockerfile's
# inline `sbt --server -batch update`, which had no retry and no time bound: the launcher fetches org.scala-sbt:sbt from
# Maven Central, and a Central 429 failed three CI runs on 2026-12-14 ("could not retrieve sbt 2.0.9").
#
#   docker-sbt-update.sh            resolve everything the build needs (`sbt --server -batch update`), up to N attempts
#   docker-sbt-update.sh assembly   `sbt --server -batch assembly` under the repository list that attempt succeeded with
#
# What each attempt does:
#   - runs under `timeout --kill-after` (a wall bound, and GNU timeout signals the whole process group, so no JVM
#     outlives its attempt);
#   - passes -Dsun.net.client.defaultConnectTimeout / -Dsun.net.client.defaultReadTimeout, which bound the launcher's and
#     the build's coursier downloads (probe D0.3: without them a server that accepts and never answers hangs forever);
#   - uses a repositories file: odd attempts Maven Central then Google's Central mirror, even attempts the mirror ONLY
#     (probe D0.6: a mirror-first list does not help while Central's metadata is cached from the failed attempt).
# Between attempts it waits backoff_base * 2^(k-1) seconds. Every failed attempt prints
# `sbt update attempt k/N failed (exit c)` to stderr; after the last the script exits 1 and the last attempt's own
# output is already in the log. Checksums stay coursier's default (SHA-1, verified when served); nothing is relaxed.
#
# After success it checks that the runner did not download a launcher jar (the pinned tarball supplies it, HEL-2138) and
# records the winning list, because coursier's cache is keyed by URL and `assembly` (which makes no network request,
# probe D0.5) must see the same list.
#
# Heap (HEL-2278): without an -Xmx the sbt runner gives the JVM 1 GB, and `assembly` ran out of it. Every sbt run here
# gets `heap_max`, chosen from a measurement (openspec change raise-image-build-sbt-heap: the compile needs about
# 1.4 to 1.9 GB; the runner has 16 GB). Any -Xmx stops the runner adding ALL its memory defaults, so -Xms and the 4 MB
# thread stack are repeated. They go before the caller's SBT_OPTS, so a caller's own -Xmx wins. `-Xlog:gc+init` prints
# the maximum the JVM really got (`Heap Max Capacity`), which scripts/check-image-build-heap.sh reads from the CI log.
#
# Test-only overrides (scripts/docker-sbt-update.selftest.sh sets them; the image build sets none of them):
# SBT_UPDATE_SBT, SBT_UPDATE_ATTEMPTS, SBT_UPDATE_BACKOFF_BASE, SBT_UPDATE_ATTEMPT_BOUND, SBT_UPDATE_KILL_AFTER,
# SBT_UPDATE_SLEEP, SBT_UPDATE_REPO_DIR, SBT_UPDATE_STATE, SBT_UPDATE_LAUNCHER_MARKER.
set -uo pipefail

mode="${1:-update}"
sbt_cmd="${SBT_UPDATE_SBT:-sbt}"
attempts="${SBT_UPDATE_ATTEMPTS:-3}"
backoff_base="${SBT_UPDATE_BACKOFF_BASE:-10}"
attempt_bound="${SBT_UPDATE_ATTEMPT_BOUND:-180}"
kill_after="${SBT_UPDATE_KILL_AFTER:-5}"
sleep_cmd="${SBT_UPDATE_SLEEP:-sleep}"
repo_dir="${SBT_UPDATE_REPO_DIR:-/usr/local/share/helio-sbt}"
state_file="${SBT_UPDATE_STATE:-/root/.cache/helio-sbt-active-repositories}"
launcher_marker="${SBT_UPDATE_LAUNCHER_MARKER:-/root/.cache/sbt/boot/sbt-launch}"
connect_ms=15000
read_ms=30000
# scripts/check-image-build-heap.sh reads the next line: keep it `heap_max=<number><unit>`, with nothing after it
heap_max=4g
jvm_opts="-Xms1024m -Xmx$heap_max -Xss4M -Xlog:gc+init:stdout"
base_opts="${SBT_OPTS:-}" # whatever the caller already set; each attempt's own flags are added to this, never to the last attempt's

sbt_opts_for() {
  printf '%s' "$jvm_opts -Dsbt.repository.config=$1 -Dsbt.override.build.repos=true -Dsun.net.client.defaultConnectTimeout=$connect_ms -Dsun.net.client.defaultReadTimeout=$read_ms $base_opts"
}

if [ "$mode" = "assembly" ]; then
  if [ ! -s "$state_file" ]; then
    echo "ERROR: no recorded repository list at $state_file; run docker-sbt-update.sh (update) first" >&2
    exit 1
  fi
  SBT_OPTS="$(sbt_opts_for "$(cat "$state_file")")"
  export SBT_OPTS
  # check-image-build-heap.sh tells the two sbt steps' log lines apart by this: `update` alone prints two heap lines
  echo "docker-sbt-update: starting assembly"
  exec "$sbt_cmd" --server -batch assembly
fi
if [ "$mode" != "update" ]; then
  echo "usage: docker-sbt-update.sh [update|assembly]" >&2
  exit 2
fi

for ((attempt = 1; attempt <= attempts; attempt++)); do
  if ((attempt > 1)); then
    "$sleep_cmd" $((backoff_base * (1 << (attempt - 2))))
  fi
  if ((attempt % 2 == 1)); then
    list="$repo_dir/docker-sbt-repositories.txt"
  else
    list="$repo_dir/docker-sbt-repositories-mirror-only.txt"
  fi
  SBT_OPTS="$(sbt_opts_for "$list")"
  export SBT_OPTS
  timeout --kill-after="$kill_after" "$attempt_bound" "$sbt_cmd" --server -batch update
  rc=$?
  if [ "$rc" -eq 0 ]; then
    if [ -e "$launcher_marker" ]; then
      echo "ERROR: sbt downloaded a launcher jar into $launcher_marker; the pinned tarball should supply it" >&2
      exit 1
    fi
    mkdir -p "$(dirname "$state_file")"
    printf '%s\n' "$list" >"$state_file"
    exit 0
  fi
  echo "sbt update attempt $attempt/$attempts failed (exit $rc)" >&2
done

echo "ERROR: sbt update failed after $attempts attempts; see the last attempt's output above" >&2
exit 1
