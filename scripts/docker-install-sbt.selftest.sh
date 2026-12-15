#!/usr/bin/env bash
# Self-test for scripts/docker-install-sbt.sh (HEL-2138). No network: fixtures are file:// URLs, and failure
# modes use a stub `curl` earlier on PATH. Usage: docker-install-sbt.selftest.sh [script-under-test]
# The optional argument lets a mutated copy of the script be run to prove each guard can go red.
set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo="$(cd "$here/.." && pwd)"
target="${1:-$here/docker-install-sbt.sh}"
real_curl="$(command -v curl)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

fails=0
pass() { echo "ok   - $1"; }
fail() { echo "FAIL - $1"; fails=$((fails + 1)); }
check() { # check <description> <command...>
  local desc="$1"
  shift
  if "$@"; then pass "$desc"; else fail "$desc"; fi
}
contains() { case "$1" in *"$2"*) return 0 ;; *) return 1 ;; esac; }

# --- fixtures ---------------------------------------------------------------
mkdir -p "$tmp/good/sbt/bin" "$tmp/other/sbt/bin" "$tmp/stubs"
printf '#!/bin/sh\necho stub-sbt\n' >"$tmp/good/sbt/bin/sbt"
chmod +x "$tmp/good/sbt/bin/sbt"
printf 'launcher' >"$tmp/good/sbt/bin/sbt-launch.jar"
tar -czf "$tmp/good.tgz" -C "$tmp/good" sbt
printf 'different' >"$tmp/other/sbt/bin/sbt"
tar -czf "$tmp/other.tgz" -C "$tmp/other" sbt
mkdir -p "$tmp/nojar/sbt/bin"
printf '#!/bin/sh\necho stub-sbt\n' >"$tmp/nojar/sbt/bin/sbt"
chmod +x "$tmp/nojar/sbt/bin/sbt"
tar -czf "$tmp/nojar.tgz" -C "$tmp/nojar" sbt
nojar_sha="$(sha256sum "$tmp/nojar.tgz" | cut -d' ' -f1)"
: >"$tmp/empty.tgz"
printf '<html><body>503 Service Unavailable</body></html>\n' >"$tmp/html.tgz"
head -c "$(($(wc -c <"$tmp/good.tgz") / 2))" "$tmp/good.tgz" >"$tmp/truncated.tgz"
good_sha="$(sha256sum "$tmp/good.tgz" | cut -d' ' -f1)"

# Stub curl: STUB_MODE=fail-once | fail-always | log-args; counts calls in $STUB_COUNT.
cat >"$tmp/stubs/curl" <<'EOF'
#!/usr/bin/env bash
n=$(($(cat "$STUB_COUNT" 2>/dev/null || echo 0) + 1))
echo "$n" >"$STUB_COUNT"
case "$STUB_MODE" in
  fail-always) echo "curl: (7) Failed to connect to stub.invalid port 443: Connection refused" >&2; exit 7 ;;
  fail-once) if [ "$n" = 1 ]; then echo "curl: (28) Operation timed out after 60000 milliseconds" >&2; exit 28; fi ;;
  log-args) echo "$*" >>"$STUB_ARGS" ;;
esac
exec "$REAL_CURL" "$@"
EOF
chmod +x "$tmp/stubs/curl"

# run_install <name> <url> <sha> [VAR=value ...]: sets $rc, $out, $dir (fresh install and bin dirs).
run_install() {
  local name="$1" url="$2" sha="$3"
  shift 3
  dir="$tmp/run-$name"
  mkdir -p "$dir"
  out="$(env SBT_INSTALL_URL="$url" SBT_INSTALL_SHA256="$sha" SBT_INSTALL_DIR="$dir/opt" SBT_BIN_DIR="$dir/bin" \
    SBT_INSTALL_ATTEMPTS=2 SBT_INSTALL_BACKOFF_BASE=0 TMPDIR="$tmp" "$@" bash "$target" 2>&1)"
  rc=$?
}

# --- cases ------------------------------------------------------------------
run_install good "file://$tmp/good.tgz" "$good_sha"
check "good artifact installs (exit 0)" test "$rc" -eq 0
check "good artifact: runner linked onto bin dir" test -x "$dir/bin/sbt"
check "good artifact: launcher jar present in the install" test -f "$dir/opt/sbt/bin/sbt-launch.jar"

for kind in empty html truncated; do
  run_install "$kind" "file://$tmp/$kind.tgz" "$good_sha"
  check "$kind body is refused (non-zero exit)" test "$rc" -ne 0
  check "$kind body: names expected checksum" contains "$out" "checksum mismatch: expected $good_sha got "
  check "$kind body: names the URL" contains "$out" "file://$tmp/$kind.tgz"
  check "$kind body: nothing installed" test ! -e "$dir/opt/sbt"
done
run_install empty "file://$tmp/empty.tgz" "$good_sha"
check "empty body: reports 0 bytes" contains "$out" "(0 bytes)"

run_install wrongsum "file://$tmp/other.tgz" "$good_sha"
check "valid tarball with the wrong checksum is refused" test "$rc" -ne 0
check "wrong checksum: names expected and actual" contains "$out" "expected $good_sha got $(sha256sum "$tmp/other.tgz" | cut -d' ' -f1)"
check "wrong checksum: nothing installed" test ! -e "$dir/opt/sbt"

run_install nojar "file://$tmp/nojar.tgz" "$nojar_sha"
check "correctly checksummed tarball without sbt-launch.jar is refused" test "$rc" -ne 0
check "missing launcher jar: message names sbt/bin/sbt-launch.jar" contains "$out" "holds no sbt/bin/sbt-launch.jar"
check "missing launcher jar: runner is not linked onto the bin dir" test ! -e "$dir/bin/sbt"

echo 0 >"$tmp/count-transient"
run_install transient "file://$tmp/good.tgz" "$good_sha" PATH="$tmp/stubs:$PATH" REAL_CURL="$real_curl" \
  STUB_MODE=fail-once STUB_COUNT="$tmp/count-transient" SBT_INSTALL_ATTEMPTS=3
check "transient failure then success installs after retry" test "$rc" -eq 0
check "transient failure: exactly 2 fetches" test "$(cat "$tmp/count-transient")" = 2

echo 0 >"$tmp/count-persistent"
run_install persistent "file://$tmp/good.tgz" "$good_sha" PATH="$tmp/stubs:$PATH" REAL_CURL="$real_curl" \
  STUB_MODE=fail-always STUB_COUNT="$tmp/count-persistent" SBT_INSTALL_ATTEMPTS=3
check "persistent transport failure fails (non-zero exit)" test "$rc" -ne 0
check "persistent failure: names the transport error" contains "$out" "download failed (curl: (7) Failed to connect to stub.invalid"
check "persistent failure: names the URL" contains "$out" "file://$tmp/good.tgz"
check "persistent failure: bounded at 3 fetches" test "$(cat "$tmp/count-persistent")" = 3
check "persistent failure: nothing installed" test ! -e "$dir/opt/sbt"

echo 0 >"$tmp/count-default"
run_install defaults "file://$tmp/good.tgz" "$good_sha" PATH="$tmp/stubs:$PATH" REAL_CURL="$real_curl" \
  STUB_MODE=fail-always STUB_COUNT="$tmp/count-default" SBT_INSTALL_ATTEMPTS=
check "default attempt bound is 3" test "$(cat "$tmp/count-default")" = 3

: >"$tmp/args"
echo 0 >"$tmp/count-args"
run_install args "file://$tmp/good.tgz" "$good_sha" PATH="$tmp/stubs:$PATH" REAL_CURL="$real_curl" \
  STUB_MODE=log-args STUB_COUNT="$tmp/count-args" STUB_ARGS="$tmp/args" \
  SBT_INSTALL_CONNECT_TIMEOUT= SBT_INSTALL_MAX_TIME=
args="$(cat "$tmp/args")"
check "fetch is bounded: --connect-timeout 15" contains "$args" "--connect-timeout 15"
check "fetch is bounded: --max-time 60" contains "$args" "--max-time 60"
check "fetch fails on HTTP errors: --fail" contains "$args" "--fail"

# --- the pin ----------------------------------------------------------------
pinned_version="$(grep -E '^SBT_VERSION=' "$target" | head -1 | cut -d= -f2)"
pinned_sha="$(grep -E '^SBT_SHA256=' "$target" | head -1 | cut -d= -f2)"
build_version="$(grep -E '^sbt.version=' "$repo/backend/project/build.properties" | cut -d= -f2 | tr -d '[:space:]')"
check "pinned sbt version equals sbt.version in backend/project/build.properties ($pinned_version vs $build_version)" \
  test -n "$pinned_version" -a "$pinned_version" = "$build_version"
check "pinned SHA-256 is 64 hex characters" bash -c '[[ "$1" =~ ^[0-9a-f]{64}$ ]]' _ "$pinned_sha"

# --- the Dockerfile uses the script, not the apt runner -----------------------
dockerfile="$repo/Dockerfile"
check "Dockerfile builder installs sbt through scripts/docker-install-sbt.sh" grep -q 'scripts/docker-install-sbt.sh' "$dockerfile"
check "Dockerfile no longer installs sbt from apt" bash -c '! grep -Eq "apt-get install[^&]*[[:space:]]sbt|repo.scala-sbt.org|apt-key" "$1"' _ "$dockerfile"
# Since HEL-2142 the resolution step is scripts/docker-sbt-update.sh (bounded, retried); its own self-test covers it.
update_script="$repo/scripts/docker-sbt-update.sh"
check "Dockerfile resolves dependencies through scripts/docker-sbt-update.sh" grep -q 'docker-sbt-update.sh' "$dockerfile"
check "the update script asserts the launcher was never downloaded" grep -q '/root/.cache/sbt/boot/sbt-launch' "$update_script"
check "the update script runs sbt in the foreground (--server)" grep -q -- '--server -batch update' "$update_script"

echo
if [ "$fails" -eq 0 ]; then
  echo "docker-install-sbt selftest: PASS"
else
  echo "docker-install-sbt selftest: FAIL ($fails failed)"
  exit 1
fi
