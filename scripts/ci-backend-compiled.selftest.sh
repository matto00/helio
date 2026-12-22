#!/usr/bin/env bash
# HEL-2210 selftest for scripts/ci-backend-compiled.sh, against a throwaway fake repo and home (the real
# ~/.cache/sbt and backend/target are never touched). Usage: ci-backend-compiled.selftest.sh [script-under-test]
# The optional argument lets broken variants be fed in to prove this test goes red against them.
set -u
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
SUT="${1:-$ROOT/scripts/ci-backend-compiled.sh}"
T="$(mktemp -d "${TMPDIR:-/tmp}/ci-backend-compiled-selftest.XXXXXX")" || exit 1
trap 'rm -rf "$T"' EXIT
fails=0
ok() { echo "ok   $1"; }
bad() { echo "FAIL $1"; fails=$((fails + 1)); }
check() { if [ "$2" = 0 ]; then ok "$1"; else bad "$1"; fi; }

# Fake compile output: target/out holds symlinks into the content-addressed store under the fake home.
build_fixture() { # $1 = root, $2 = home
  mkdir -p "$1/backend/target/out/jvm/classes" "$1/backend/target/out/jvm/test-reports" "$2/.cache/sbt/v2/cas"
  echo "class-bytes" > "$2/.cache/sbt/v2/cas/blob1"
  ln -s "$2/.cache/sbt/v2/cas/blob1" "$1/backend/target/out/jvm/classes/A.class"
  echo "stale-report" > "$1/backend/target/out/jvm/test-reports/TEST-X.xml"
}

run() { HELIO_COMPILED_ROOT="$ROOT_A" HELIO_COMPILED_HOME="$HOME_A" bash "$SUT" "$@"; }

ROOT_A="$T/a/repo"; HOME_A="$T/a/home"
build_fixture "$ROOT_A" "$HOME_A"
ART="$T/artifact"
run pack "$ART" > "$T/pack.out" 2>&1
check "pack exits 0" $?

# Receiving side: same absolute layout, nothing in it yet (the leg's sbt-diskcache restore is simulated as empty).
rm -rf "$T/a"
mkdir -p "$ROOT_A" "$HOME_A"
run unpack "$ART" > "$T/unpack.out" 2>&1
check "unpack exits 0" $?

test -L "$ROOT_A/backend/target/out/jvm/classes/A.class"
check "the symlink into the store is kept as a symlink" $?
[ "$(cat "$ROOT_A/backend/target/out/jvm/classes/A.class" 2>/dev/null)" = "class-bytes" ]
check "the symlink resolves to the store blob" $?
test ! -e "$ROOT_A/backend/target/out/jvm/test-reports/TEST-X.xml"
check "test-reports are excluded from the hand-off" $?
grep -q "dangling symlinks under backend/target/out: 0" "$T/unpack.out"
check "unpack reports zero dangling symlinks" $?

# An archive pair that does not belong together (store missing) is refused loudly.
rm -rf "$T/a"; mkdir -p "$ROOT_A" "$HOME_A"
rm -f "$ART/sbt-cache.tar.zst"
run unpack "$ART" > "$T/missing.out" 2>&1
rc=$?
[ "$rc" -ne 0 ] && grep -q "::error::.*re-run the backend-compile job too" "$T/missing.out"
check "a missing archive fails with an ::error:: naming the backend-compile re-run" $?

# A store that lacks what the links point at is refused loudly (dangling links after unpack).
rm -rf "$T/b" "$ART"; ROOT_A="$T/b/repo"; HOME_A="$T/b/home"
build_fixture "$ROOT_A" "$HOME_A"
rm -f "$HOME_A/.cache/sbt/v2/cas/blob1"
echo other > "$HOME_A/.cache/sbt/v2/cas/blob2"
run pack "$ART" > /dev/null 2>&1
rm -rf "$T/b"; mkdir -p "$ROOT_A" "$HOME_A"
run unpack "$ART" > "$T/dangling.out" 2>&1
rc=$?
[ "$rc" -ne 0 ] && grep -q "::error::.*dangling symlink" "$T/dangling.out"
check "dangling symlinks after unpack fail with an ::error::" $?

# check-log: counts what the leg's sbt compiled under helio-backend (main and test), ignores the meta-build, never fails.
printf '%s\n' \
  '[info] compiling 1 Scala source to /w/backend/project/target/scala-3.7.1/sbt-3-build-classes ...' \
  '[info] compiling 225 Scala sources to /w/backend/target/out/jvm/scala-2.13.15/helio-backend/classes ...' \
  $'\033[0m[\033[0minfo\033[0m] compiling 1489 Scala sources to /w/backend/target/out/jvm/scala-2.13.15/helio-backend/test-classes ...' \
  > "$T/stale.log"
run check-log "$T/stale.log" > "$T/stale.out" 2>&1
rc=$?
[ "$rc" -eq 0 ] && grep -q "::warning::.*compiled 1714 Scala source" "$T/stale.out"
check "check-log warns with the helio-backend count (main + test, not the meta-build) and exits 0" $?
printf '%s\n' '[info] set current project to helio-backend' '[success] elapsed time: 1 s, cache 100%' > "$T/clean.log"
run check-log "$T/clean.log" > "$T/clean.out" 2>&1
rc=$?
[ "$rc" -eq 0 ] && grep -q "compiled 0 Scala sources of helio-backend, as intended" "$T/clean.out" && ! grep -q "::warning::" "$T/clean.out"
check "check-log is quiet for a leg that compiled nothing" $?

if [ "$fails" -ne 0 ]; then echo "ci-backend-compiled selftest: $fails FAILED"; exit 1; fi
echo "ci-backend-compiled selftest: all passed"
