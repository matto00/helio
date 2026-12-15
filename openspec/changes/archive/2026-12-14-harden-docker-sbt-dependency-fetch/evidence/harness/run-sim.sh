#!/usr/bin/env bash
# HEL-2142 simulation harness: runs ONE builder-stage step inside a prepared builder image, with two fake
# repositories (scripts/docker-sbt-fake-repo.mjs) on 127.0.0.1:18401 / :18402, then stops everything it started.
#
#   run-sim.sh IMAGE STEP_FILE FAKE_A_ARGS FAKE_B_ARGS [COPY_SPEC...]
#
# IMAGE      a local image that is the Dockerfile's builder stage through the four build-file COPYs (steps 1-8)
# STEP_FILE  a file holding the exact shell text of the step to run (cd /build is implied; red = main's literal RUN)
# FAKE_*     the fake repository's CLI arguments, one string each (use "-" for "no limit, plain proxy")
# COPY_SPEC  `host-path:container-path` pairs copied into the created container before it starts (repositories
#            files, and for green runs the new scripts)
#
# Nothing is bind-mounted. The container is created, copied into, started attached, and removed by exact id; the
# fakes are stopped by exact PID. Container stdout/stderr is printed raw; the fakes' request logs follow.
set -uo pipefail

image="$1"
step_file="$2"
fake_a_args="$3"
fake_b_args="$4"
shift 4

here="$(cd "$(dirname "$0")" && pwd)"
repo_root="$(cd "$here/../../../../../.." && pwd)"
fake="$repo_root/scripts/docker-sbt-fake-repo.mjs"
work="${SIM_WORK:-/home/matt/Development/helio/.concertino/scratch/HEL-2142/sim}"
mkdir -p "$work"
[ "$fake_a_args" = "-" ] && fake_a_args=""
[ "$fake_b_args" = "-" ] && fake_b_args=""

pids=()
cid=""
cleanup() {
  [ -n "$cid" ] && docker rm -f "$cid" >/dev/null 2>&1
  for p in "${pids[@]}"; do kill "$p" 2>/dev/null; done
}
trap cleanup EXIT

# shellcheck disable=SC2086
node "$fake" --port 18401 $fake_a_args >"$work/fake-a.log" 2>&1 &
pids+=($!)
# shellcheck disable=SC2086
node "$fake" --port 18402 $fake_b_args >"$work/fake-b.log" 2>&1 &
pids+=($!)
sleep 1

step="$(cat "$step_file")"
cid="$(docker create --network host -w /build "$image" bash -c "$step")"
for spec in "$@"; do
  docker cp "${spec%%:*}" "$cid:${spec#*:}" || exit 2
done

echo "### step ($step_file):"
echo "$step"
echo "### container stdout/stderr:"
# The Scala compiler prints the same 12 `-- Warning: /build/backend/build.sbt:NNN` blocks (colored, about 70 lines)
# every time sbt loads the build; the awk below collapses them into one marker line and touches nothing else.
nice -n 19 docker start -a "$cid" 2>&1 | awk '
  /Warning: \/build\/backend\/build\.sbt/ { if (!skipping) { skipping = 1; blocks = 0 } blocks++; next }
  skipping && /^\[(info|success|error|warn)\]/ { printf "[... %d build.sbt compiler warning blocks elided by run-sim.sh ...]\n", blocks; skipping = 0 }
  !skipping { print }
  END { if (skipping) printf "[... %d build.sbt compiler warning blocks elided by run-sim.sh ...]\n", blocks }'
rc=${PIPESTATUS[0]}
echo "### step exit code: $rc"
echo "### fake A (127.0.0.1:18401) args: ${fake_a_args:-none}; requests by outcome:"
sed -E 's/^[A-Z]+ [^ ]+ -> //' "$work/fake-a.log" | sort | uniq -c
echo "### fake B (127.0.0.1:18402) args: ${fake_b_args:-none}; requests by outcome:"
sed -E 's/^[A-Z]+ [^ ]+ -> //' "$work/fake-b.log" | sort | uniq -c
exit "$rc"
