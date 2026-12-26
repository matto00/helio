#!/usr/bin/env bash
# Self-test for scripts/docker-sbt-update.sh (HEL-2142) and scripts/check-image-build-heap.sh (HEL-2278). No network: a
# stub `sbt` stands in for the real one and a stub `sleep` records the backoff it was asked for.
# Usage: docker-sbt-update.selftest.sh [script-under-test [heap-check-under-test [ci-workflow-under-test]]]
# The optional arguments let mutated copies be run to prove each guard can go red (the `evidence/mutations.txt` of the
# OpenSpec changes harden-docker-sbt-dependency-fetch and raise-image-build-sbt-heap).
set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo="$(cd "$here/.." && pwd)"
target="${1:-$here/docker-sbt-update.sh}"
heap_check="${2:-$here/check-image-build-heap.sh}"
workflow="${3:-$repo/.github/workflows/ci.yml}"
tmp="$(mktemp -d)"
child_pid_file="$tmp/hang-child.pid"
cleanup() {
  # a mutant without the process-group kill leaves the stub's `sleep` behind: remove it by its recorded pid
  if [ -s "$child_pid_file" ]; then kill "$(cat "$child_pid_file")" 2>/dev/null; fi
  rm -rf "$tmp"
}
trap cleanup EXIT

fails=0
pass() { echo "ok   - $1"; }
fail() { echo "FAIL - $1"; fails=$((fails + 1)); }
check() { # check <description> <command...>
  local desc="$1"
  shift
  if "$@"; then pass "$desc"; else fail "$desc"; fi
}
contains() { case "$1" in *"$2"*) return 0 ;; *) return 1 ;; esac; }

# --- stubs --------------------------------------------------------------------
mkdir -p "$tmp/stubs"
# Stub sbt. STUB_FAIL_UNTIL=k: attempts 1..k fail (exit 7) with a resolution error, later ones succeed.
# STUB_MODE=hang: forks a child `sleep` and waits (a stalled download). Every call records its args, SBT_OPTS and the
# repositories file named in SBT_OPTS.
cat >"$tmp/stubs/sbt" <<'EOF'
#!/usr/bin/env bash
n=$(($(cat "$STUB_COUNT" 2>/dev/null || echo 0) + 1))
echo "$n" >"$STUB_COUNT"
echo "$*" >>"$STUB_ARGS"
echo "$SBT_OPTS" >>"$STUB_OPTS"
printf '%s\n' "$SBT_OPTS" | grep -o -- '-Dsbt.repository.config=[^ ]*' | sed 's#.*/##' >>"$STUB_LISTS"
if [ "${STUB_MODE:-}" = "hang" ]; then
  # the child must not hold the test's output pipe open, or `$(...)` would wait for it and the test's outer timeout
  # (which kills the whole process group) would hide a script that fails to clean up after itself
  sleep 300 >/dev/null 2>&1 &
  echo $! >"$STUB_CHILD"
  wait
fi
if [ "$n" -le "${STUB_FAIL_UNTIL:-0}" ]; then
  echo "stub resolution error (attempt $n): could not retrieve sbt 2.0.9" >&2
  exit 7
fi
echo "stub sbt ok (attempt $n)"
EOF
printf '#!/usr/bin/env bash\necho "$1" >>"$STUB_SLEEPS"\n' >"$tmp/stubs/sleep"
chmod +x "$tmp/stubs/sbt" "$tmp/stubs/sleep"

# run_update <name> <mode> [VAR=value ...]: sets $rc, $out, $dir and the recorders $count/$lists/$sleeps/$args/$opts.
run_update() {
  local name="$1" mode="$2"
  shift 2
  dir="$tmp/run-$name"
  mkdir -p "$dir"
  : >"$dir/lists" && : >"$dir/sleeps" && : >"$dir/args" && : >"$dir/opts"
  out="$(env SBT_UPDATE_SBT="$tmp/stubs/sbt" SBT_UPDATE_SLEEP="$tmp/stubs/sleep" SBT_UPDATE_REPO_DIR="$here" \
    SBT_UPDATE_STATE="$dir/state" SBT_UPDATE_LAUNCHER_MARKER="$dir/launcher-marker" \
    STUB_COUNT="$dir/count" STUB_ARGS="$dir/args" STUB_OPTS="$dir/opts" STUB_LISTS="$dir/lists" \
    STUB_SLEEPS="$dir/sleeps" STUB_CHILD="$child_pid_file" "$@" \
    timeout --kill-after=2 25 bash "$target" $mode 2>&1)"
  rc=$?
  count="$(cat "$dir/count" 2>/dev/null || echo 0)"
  lists="$(tr '\n' ' ' <"$dir/lists" | sed 's/ $//')"
  sleeps="$(tr '\n' ' ' <"$dir/sleeps" | sed 's/ $//')"
}
central=docker-sbt-repositories.txt
mirror=docker-sbt-repositories-mirror-only.txt

# --- first attempt succeeds ---------------------------------------------------
run_update ok update
check "success on attempt 1 exits 0" test "$rc" -eq 0
check "success on attempt 1: sbt ran once" test "$count" = 1
check "success on attempt 1: no backoff" test -z "$sleeps"
check "attempt 1 uses the Central-first list" test "$lists" = "$central"
check "sbt is run as 'sbt --server -batch update'" test "$(head -1 "$dir/args")" = "--server -batch update"
opts="$(head -1 "$dir/opts")"
check "attempt passes -Dsbt.override.build.repos=true" contains "$opts" "-Dsbt.override.build.repos=true"
check "attempt bounds download connects (15 s)" contains "$opts" "-Dsun.net.client.defaultConnectTimeout=15000"
check "attempt bounds download reads (30 s)" contains "$opts" "-Dsun.net.client.defaultReadTimeout=30000"
check "the winning list is recorded" bash -c 'case "$(cat "$1")" in */docker-sbt-repositories.txt) exit 0 ;; *) exit 1 ;; esac' _ "$dir/state"

# --- transient failure, then success ------------------------------------------
run_update retry update STUB_FAIL_UNTIL=1
check "failure then success exits 0" test "$rc" -eq 0
check "retry: sbt ran twice" test "$count" = 2
check "retry: the failed attempt is reported with its exit code" contains "$out" "sbt update attempt 1/3 failed (exit 7)"
check "retry: exactly one backoff of 10 s" test "$sleeps" = "10"
check "retry: attempt 2 switches to the mirror-only list" test "$lists" = "$central $mirror"
check "retry: the winning list is the mirror-only one" bash -c 'case "$(cat "$1")" in */docker-sbt-repositories-mirror-only.txt) exit 0 ;; *) exit 1 ;; esac' _ "$dir/state"

# --- assembly runs under the winning list -------------------------------------
run_assembly_from="$dir"
dir="$tmp/run-assembly"
mkdir -p "$dir"
: >"$dir/lists" && : >"$dir/sleeps" && : >"$dir/args" && : >"$dir/opts"
cp "$run_assembly_from/state" "$dir/state"
out="$(env SBT_UPDATE_SBT="$tmp/stubs/sbt" SBT_UPDATE_STATE="$dir/state" STUB_COUNT="$dir/count" STUB_ARGS="$dir/args" \
  STUB_OPTS="$dir/opts" STUB_LISTS="$dir/lists" STUB_SLEEPS="$dir/sleeps" STUB_CHILD="$child_pid_file" \
  bash "$target" assembly 2>&1)"
rc=$?
check "assembly mode exits 0" test "$rc" -eq 0
check "assembly mode runs 'sbt --server -batch assembly'" test "$(head -1 "$dir/args")" = "--server -batch assembly"
check "assembly mode uses the list that attempt 2 succeeded with" test "$(tr -d '\n' <"$dir/lists")" = "$mirror"
out="$(env SBT_UPDATE_SBT="$tmp/stubs/sbt" SBT_UPDATE_STATE="$tmp/no-such-state" bash "$target" assembly 2>&1)"
rc=$?
check "assembly mode without a recorded list fails" test "$rc" -ne 0
check "assembly mode without a recorded list says so" contains "$out" "no recorded repository list"

# --- every attempt fails -------------------------------------------------------
run_update fail update STUB_FAIL_UNTIL=99
check "all attempts failing exits non-zero" test "$rc" -ne 0
check "all failing: bounded at 3 attempts" test "$count" = 3
check "all failing: each attempt is reported" bash -c 'for k in 1 2 3; do case "$1" in *"sbt update attempt $k/3 failed (exit 7)"*) ;; *) exit 1 ;; esac; done' _ "$out"
check "all failing: backoff is 10 s then 20 s" test "$sleeps" = "10 20"
check "all failing: lists alternate Central-first, mirror-only, Central-first" test "$lists" = "$central $mirror $central"
check "all failing: the last attempt's own error is in the output" contains "$out" "stub resolution error (attempt 3)"
check "all failing: the final line says the step failed" contains "$out" "sbt update failed after 3 attempts"
check "all failing: no list is recorded" test ! -e "$dir/state"

run_update grow update STUB_FAIL_UNTIL=99 SBT_UPDATE_ATTEMPTS=5
check "backoff doubles: 10 20 40 80 over 5 attempts" test "$sleeps" = "10 20 40 80"

run_update defaults update STUB_FAIL_UNTIL=99 SBT_UPDATE_ATTEMPTS= SBT_UPDATE_BACKOFF_BASE=
check "default attempt bound is 3" test "$count" = 3
check "default backoff base is 10 s" test "$sleeps" = "10 20"
check "default per-attempt wall bound is 180 s" grep -q 'SBT_UPDATE_ATTEMPT_BOUND:-180' "$target"

run_update opts update STUB_FAIL_UNTIL=99 SBT_OPTS=-Dcaller.flag=1
check "the caller's own SBT_OPTS reach every attempt" test "$(grep -c -- '-Dcaller.flag=1' "$dir/opts")" = 3
check "SBT_OPTS flags do not accumulate across attempts" test "$(sed -n 3p "$dir/opts" | grep -o -- '-Dsbt.repository.config' | wc -l)" = 1

# --- a stalled attempt is cut off and leaves nothing behind --------------------
rm -f "$child_pid_file"
run_update hang update STUB_MODE=hang SBT_UPDATE_ATTEMPTS=1 SBT_UPDATE_ATTEMPT_BOUND=2 SBT_UPDATE_KILL_AFTER=1
check "a hanging attempt is cut off by the wall bound (exit 124 reported)" contains "$out" "sbt update attempt 1/1 failed (exit 124)"
check "a hanging attempt fails the step" test "$rc" -ne 0
check "a hanging attempt's child process does not survive it" bash -c '! kill -0 "$(cat "$1")" 2>/dev/null' _ "$child_pid_file"

# --- the launcher-jar assertion -------------------------------------------------
dir="$tmp/run-marker"
mkdir -p "$dir"
: >"$dir/launcher-marker"
run_update marker update SBT_UPDATE_LAUNCHER_MARKER="$dir/launcher-marker"
check "a downloaded launcher jar fails the step even when sbt succeeded" test "$rc" -ne 0
check "launcher jar: the message names the marker path" contains "$out" "sbt downloaded a launcher jar into $dir/launcher-marker"
check "launcher jar: no list is recorded" test ! -e "$dir/state"

# --- the committed lists --------------------------------------------------------
central_list="$(cat "$here/$central")"
mirror_list="$(cat "$here/$mirror")"
mirror_url="https://maven-central.storage-download.googleapis.com/maven2/"
check "Central-first list names Maven Central" contains "$central_list" "https://repo1.maven.org/maven2/"
check "Central-first list names the Google mirror" contains "$central_list" "$mirror_url"
check "mirror-only list names the Google mirror" contains "$mirror_list" "$mirror_url"
check "mirror-only list does not name Maven Central" bash -c '! grep -v "^#" "$1" | grep -q "repo1.maven.org"' _ "$here/$mirror"
check "both lists keep the local repository" bash -c 'grep -q "^  local$" "$1" && grep -q "^  local$" "$2"' _ "$here/$central" "$here/$mirror"

# --- the Dockerfile uses the script ---------------------------------------------
dockerfile="$repo/Dockerfile"
check "Dockerfile resolves with docker-sbt-update.sh" grep -q 'RUN cd backend && /usr/local/bin/docker-sbt-update.sh$' "$dockerfile"
check "Dockerfile assembles with docker-sbt-update.sh assembly" grep -q 'docker-sbt-update.sh assembly' "$dockerfile"
check "Dockerfile copies both repository lists" bash -c 'grep -q "docker-sbt-repositories.txt" "$1" && grep -q "docker-sbt-repositories-mirror-only.txt" "$1"' _ "$dockerfile"
check "Dockerfile has no inline unbounded 'sbt --server -batch update'" bash -c '! grep -v "^#" "$1" | grep -q "sbt --server -batch update"' _ "$dockerfile"

# --- the builder's sbt heap (HEL-2278) ------------------------------------------
heap_flags="-Xms1024m -Xmx4g -Xss4M -Xlog:gc+init:stdout"
last_xmx() { grep -o -- '-Xmx[^ ]*' <<<"$1" | tail -1; }
check "update mode sets the heap, stack size and heap log" contains "$(head -1 "$tmp/run-ok/opts")" "$heap_flags"
check "assembly mode sets the heap, stack size and heap log" contains "$(head -1 "$tmp/run-assembly/opts")" "$heap_flags"
run_update caller-xmx update SBT_OPTS=-Xmx2g
check "update mode: a caller's own -Xmx comes last, so it wins" test "$(last_xmx "$(head -1 "$dir/opts")")" = "-Xmx2g"
: >"$dir/opts"
asm_out="$(env SBT_OPTS=-Xmx2g SBT_UPDATE_SBT="$tmp/stubs/sbt" SBT_UPDATE_STATE="$dir/state" STUB_COUNT="$dir/count" \
  STUB_ARGS="$dir/args" STUB_OPTS="$dir/opts" STUB_LISTS="$dir/lists" bash "$target" assembly 2>&1)"
check "assembly mode: a caller's own -Xmx comes last, so it wins" test "$(last_xmx "$(head -1 "$dir/opts")")" = "-Xmx2g"
check "assembly mode marks where its log lines start" test "$(head -1 <<<"$asm_out")" = "docker-sbt-update: starting assembly"

# --- the check on the image build's log ------------------------------------------
good='[0.003s][info][gc,init] Heap Max Capacity: 4G'
prefixed='#21 3.514 [0.003s][info][gc,init] Heap Max Capacity: 4G' # BuildKit prefixes every line
# the real line of the failed docker-image job 160413760433
gc_warning='#21 65.08 [warn] In the last 10 seconds, 5.170 CPU seconds (53.6%) of GC pause were spent in GC. [Heap: 0.04GB free of 1.00GB, max 1.00GB] Consider increasing the JVM heap using `-Xmx` or try a different collector, e.g. `-XX:+UseG1GC`, for better performance.'
run_check() { # run_check <name> <script-with-the-heap> [log line ...]: sets $rc and $out
  local name="$1" source_script="$2"
  shift 2
  printf '%s\n' "$@" >"$tmp/log-$name"
  out="$(bash "$heap_check" "$tmp/log-$name" "$source_script" 2>&1)"
  rc=$?
}
rejects() { test "$rc" -eq 1 && contains "$out" "$1"; } # exit 1 AND the named reason, so a crash is not a rejection

marker='#21 0.2 docker-sbt-update: starting assembly' # printed by assembly mode: update's lines are before it

run_check ok "$target" "$good" "$marker" "$prefixed"
check "heap check passes with a 4G line in each sbt step and no GC warning" test "$rc" -eq 0
run_check gc "$target" "$good" "$marker" "$prefixed" "$gc_warning"
check "heap check fails on sbt's GC warning" rejects "spent more than half"
check "heap check says which file and setting to raise" contains "$out" "raise heap_max in scripts/docker-sbt-update.sh"
# `update` starts two JVMs on a cold boot, so two lines do not show that `assembly` got the heap
run_check noasm "$target" "$good" "$prefixed" "$marker"
check "heap check fails when only the update step shows its heap" rejects "the assembly step shows no"
run_check noupdate "$target" "$marker" "$good" "$prefixed"
check "heap check fails when only the assembly step shows its heap" rejects "the update step shows no"
run_check nomarker "$target" "$good" "$prefixed"
check "heap check fails when it cannot tell the sbt steps apart" rejects "no 'docker-sbt-update: starting assembly' line"
run_check small "$target" "$good" "$marker" '#21 2.1 [0.003s][info][gc,init] Heap Max Capacity: 1G'
check "heap check fails when any sbt step got another heap" rejects "got a maximum heap of 1G, not 4G"
sed 's/^heap_max=.*/heap_max=6g/' "$target" >"$tmp/update-6g.sh"
run_check raised "$tmp/update-6g.sh" "${good/4G/6G}" "$marker" "${prefixed/4G/6G}"
check "heap check reads the expected heap from the script" test "$rc" -eq 0
grep -v '^heap_max=' "$target" >"$tmp/update-noheap.sh"
run_check noheap "$tmp/update-noheap.sh" "$good" "$marker" "$prefixed"
check "heap check fails when it cannot read the configured heap" rejects "cannot read heap_max"
out="$(bash "$heap_check" "$tmp/no-such-log" "$target" 2>&1)"
rc=$?
check "heap check fails when the log is missing" rejects "cannot read the build log"

# --- the CI docker-image job runs the check ---------------------------------------
job="$(awk '/^  [A-Za-z0-9_-]+:$/ { in_job = ($1 == "docker-image:") } in_job' "$workflow" | grep -v '^ *#')"
step() { awk -v name="$1" '/^      - / { in_step = index($0, "- name: " name) > 0 } in_step' <<<"$job"; }
build_step="$(step "Build image")"
check_step="$(step "Check the image build's sbt heap")"
check "CI build step sets pipefail before docker build" bash -c 'p=$(grep -n "set -o pipefail" <<<"$1" | head -1 | cut -d: -f1); b=$(grep -n "docker build " <<<"$1" | head -1 | cut -d: -f1); [ -n "$p" ] && [ -n "$b" ] && [ "$p" -lt "$b" ]' _ "$build_step"
check "CI build step saves stdout and stderr with tee" grep -qE 'docker build .* 2>&1 \| tee "\$RUNNER_TEMP/docker-build\.log"$' <<<"$build_step"
check "CI checks the saved build log" grep -qE 'run: bash scripts/check-image-build-heap\.sh "\$RUNNER_TEMP/docker-build\.log"$' <<<"$check_step"
check "CI heap check step cannot be skipped or ignored" bash -c '[ -n "$1" ] && ! grep -qE "^ +(if|continue-on-error):" <<<"$1"' _ "$check_step"

echo
if [ "$fails" -eq 0 ]; then
  echo "docker-sbt-update selftest: PASS"
else
  echo "docker-sbt-update selftest: FAIL ($fails failed)"
  exit 1
fi
