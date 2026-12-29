#!/usr/bin/env bash
# HEL-2312: a browser test group restores the compile output a push to `main` saved, before it starts its backend
# (.github/actions/e2e-setup). Restore only: no group saves it. sbt decides by content what still has to compile.
#
#   ci-e2e-compile-cache.sh decide [repo]           is the change small enough for the restore to pay off?
#   ci-e2e-compile-cache.sh check <key> <outcome>   throw an incomplete restore away
#
# decide compares HEAD^1 with HEAD (on a pull request the merge commit against the base tip; on main the previous
# push), so the checkout needs `fetch-depth: 2`. It writes `restore=true|false` to GITHUB_OUTPUT. It only decides
# speed: neither answer can make a group run old code.
#
# check takes the restore step's `cache-matched-key` and outcome. The cache action hides a failed or cut-short unpack
# (the step succeeds with no key) and leaves the files it had written, and sbt does not look again inside a class
# directory that exists. So anything less than a whole restore is deleted and the group compiles everything.
# It deletes backend/target/out and ~/.cache/sbt/v2, so outside GitHub Actions it runs only with both
# HELIO_E2E_CACHE_ROOT (the repo root) and HELIO_E2E_CACHE_HOME set.
set -euo pipefail

# Above this many changed files under backend/src/main zinc's two compile rounds cost as much as a full compile
# (openspec/changes/archive/*restore-compile-cache-in-e2e/design.md, D2).
MAX_MAIN_FILES=15

decided() { # $1 = true|false, $2 = reason
  echo "ci-e2e-compile-cache: restore=$1 -- $2"
  if [ -n "${GITHUB_OUTPUT:-}" ]; then echo "restore=$1" >> "$GITHUB_OUTPUT"; fi
}

changed() { # $1 = repo, rest = pathspecs
  local repo="$1"
  shift
  git -C "$repo" diff --no-renames --name-only HEAD^1 HEAD -- "$@"
}

decide() {
  local repo main_files build_files count
  repo="${1:-$(git rev-parse --show-toplevel)}"
  # The build-definition set is the one scripts/ci-backend-cache-key.sh keys on, without the sources.
  if ! main_files="$(changed "$repo" backend/src/main)" ||
    ! build_files="$(changed "$repo" backend/build.sbt ':(glob)backend/project/*.scala' \
      ':(glob)backend/project/*.sbt' backend/project/build.properties)"; then
    decided false "the change could not be read (no parent commit? the checkout needs fetch-depth: 2)"
    return
  fi
  if [ -n "$build_files" ]; then
    decided false "a backend build definition changed ($(printf '%s\n' "$build_files" | head -1))"
    return
  fi
  count="$(printf '%s' "$main_files" | grep -c '' || true)"
  if [ "$count" -gt "$MAX_MAIN_FILES" ]; then
    decided false "$count file(s) changed under backend/src/main, more than $MAX_MAIN_FILES"
  else
    decided true "$count file(s) changed under backend/src/main, at most $MAX_MAIN_FILES"
  fi
}

check() {
  local key="$1" outcome="$2" root home_dir out store why="" dangling
  if [ "${GITHUB_ACTIONS:-}" != true ] && { [ -z "${HELIO_E2E_CACHE_ROOT:-}" ] || [ -z "${HELIO_E2E_CACHE_HOME:-}" ]; }; then
    echo "ci-e2e-compile-cache: refusing to run 'check' (it deletes) outside CI without HELIO_E2E_CACHE_ROOT and HELIO_E2E_CACHE_HOME" >&2
    exit 2
  fi
  root="${HELIO_E2E_CACHE_ROOT:-$(git rev-parse --show-toplevel)}"
  home_dir="${HELIO_E2E_CACHE_HOME:-$HOME}"
  out="$root/backend/target/out"
  store="$home_dir/.cache/sbt/v2"

  if [ -z "$key" ] || [ "$outcome" != success ]; then
    if [ ! -e "$out" ]; then
      echo "ci-e2e-compile-cache: nothing arrived (matched key '${key}', restore step ${outcome}); the backend compiles everything"
      return
    fi
    why="backend/target/out exists but the restore step reported no whole entry (matched key '${key}', outcome ${outcome})"
  elif [ ! -d "$out" ]; then
    why="backend/target/out is missing"
  elif [ ! -d "$store/cas" ]; then
    why="the sbt store (~/.cache/sbt/v2/cas) is missing"
  else
    dangling="$(find "$out" -xtype l | wc -l)"
    if [ "$dangling" -ne 0 ]; then why="$dangling link(s) under backend/target/out point nowhere"; fi
  fi

  if [ -n "$why" ]; then
    rm -rf -- "$out" "$store"
    echo "::warning::ci-e2e-compile-cache: incomplete restore: $why. Deleted backend/target/out and ~/.cache/sbt/v2; the backend compiles everything."
    return
  fi
  echo "ci-e2e-compile-cache: restored $key; sbt compiles only what differs"
}

case "${1:-}" in
  decide) decide "${2:-}" ;;
  check)
    [ "$#" -eq 3 ] || { echo "usage: ci-e2e-compile-cache.sh check <matched-key> <outcome>" >&2; exit 2; }
    check "$2" "$3"
    ;;
  *)
    echo "usage: ci-e2e-compile-cache.sh decide [repo] | check <matched-key> <outcome>" >&2
    exit 2
    ;;
esac
