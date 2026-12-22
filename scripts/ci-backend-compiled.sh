#!/usr/bin/env bash
# HEL-2210: hand the `backend-compile` job's output to the backend test legs.
#
#   ci-backend-compiled.sh pack   <dir>   tar the compile output into <dir> (created if needed)
#   ci-backend-compiled.sh unpack <dir>   restore it from <dir> (additive: nothing is deleted)
#
# What is handed off (the same two paths the main-push compile-cache entry holds, test reports excluded):
#   backend/target/out   sbt 2 compile outputs, which are SYMLINKS into its content-addressed store
#   ~/.cache/sbt         that store (v2/cas) plus sbt's disk cache
# `actions/upload-artifact` on the directories themselves would dereference the symlinks, so they travel as tar
# archives (symlinks kept, zstd). The artifact is uploaded with compression-level 0: the archives are already
# compressed. Overrides for a local round trip: HELIO_COMPILED_ROOT (the repo root), HELIO_COMPILED_HOME (the home).
#
# Every step is timed (seconds on stdout) so the CI log carries the cost of the hand-off.
set -euo pipefail

mode="${1:-}"
dir="${2:-}"
case "$mode" in
  pack | unpack | check-log) ;;
  *)
    echo "usage: ci-backend-compiled.sh pack|unpack <dir> | check-log <sbt.log>" >&2
    exit 2
    ;;
esac
[ -n "$dir" ] || { echo "ci-backend-compiled.sh: missing <dir>" >&2; exit 2; }

# check-log: a test leg that compiled anything of the backend's own (main or test classes) did not get what the
# compile job produced. Never fails (a fallback recompile is slower, not wrong); it says so in the log.
if [ "$mode" = check-log ]; then
  [ -f "$dir" ] || { echo "ci-backend-compiled: no sbt log at $dir to check"; exit 0; }
  total=0
  while read -r n; do total=$((total + n)); done < <(sed 's/\x1b\[[0-9;?]*[A-Za-z]//g' "$dir" |
    sed -nE 's/.*compiling ([0-9]+) Scala sources? to .*\/helio-backend\/(test-)?classes.*/\1/p')
  if [ "$total" -gt 0 ]; then
    echo "::warning::ci-backend-compiled: this leg compiled $total Scala source(s) of helio-backend after restoring the compile job's hand-off; it should compile 0 (stale or incomplete hand-off). The tests still ran."
  else
    echo "ci-backend-compiled: this leg compiled 0 Scala sources of helio-backend, as intended"
  fi
  exit 0
fi

root="${HELIO_COMPILED_ROOT:-$(git rev-parse --show-toplevel)}"
home_dir="${HELIO_COMPILED_HOME:-$HOME}"
out_tar="$dir/target-out.tar.zst"
cas_tar="$dir/sbt-cache.tar.zst"

now() { date +%s; }
timed() {
  local label="$1"
  shift
  local t0
  t0="$(now)"
  "$@"
  echo "ci-backend-compiled: $label took $(($(now) - t0)) s"
}

case "$mode" in
  pack)
    [ -d "$root/backend/target/out" ] || { echo "::error::ci-backend-compiled: $root/backend/target/out is missing; nothing to hand off"; exit 1; }
    [ -d "$home_dir/.cache/sbt" ] || { echo "::error::ci-backend-compiled: $home_dir/.cache/sbt is missing; nothing to hand off"; exit 1; }
    mkdir -p "$dir"
    timed "pack target/out" tar --zstd --exclude='*/test-reports' -cf "$out_tar" -C "$root" backend/target/out
    timed "pack ~/.cache/sbt" tar --zstd -cf "$cas_tar" -C "$home_dir" .cache/sbt
    ls -l "$out_tar" "$cas_tar"
    ;;
  unpack)
    for f in "$out_tar" "$cas_tar"; do
      [ -s "$f" ] || { echo "::error::ci-backend-compiled: $f is missing or empty; re-run the backend-compile job too"; exit 1; }
    done
    mkdir -p "$home_dir/.cache" "$root/backend/target"
    timed "unpack ~/.cache/sbt" tar --zstd -xf "$cas_tar" -C "$home_dir"
    timed "unpack target/out" tar --zstd -xf "$out_tar" -C "$root"
    # A symlink into the store that points nowhere means the two archives do not belong together.
    dangling="$(find "$root/backend/target/out" -xtype l | wc -l)"
    echo "ci-backend-compiled: dangling symlinks under backend/target/out: $dangling"
    if [ "$dangling" -ne 0 ]; then
      echo "::error::ci-backend-compiled: $dangling dangling symlink(s) after unpack; re-run the backend-compile job too"
      exit 1
    fi
    ;;
esac
