#!/usr/bin/env bash
# real.sh <mode> <stall-count> <lowspeed-seconds|none> <cap-seconds> [sparse]
# Runs the real, unmodified actions/checkout v7 (dist/index.js) against the local stalling server.
set -u
S=/home/matt/Development/helio/.concertino/scratch/HEL-2319
P=$S/probe
mode=$1 count=$2 low=$3 cap=$4
w=$(mktemp -d "$P/r.XXXXXX")
mkdir -p "$w/home" "$w/tmp" "$w/ws" "$w/root/o"
cp -r "$P/srv/r.git" "$w/root/o/r"
: >"$w/state"; : >"$w/output"; echo '{}' >"$w/event.json"
node "$P/server.mjs" "$w/root" "$mode" "$count" >"$w/port" 2>"$w/server.log" &
spid=$!
for _ in $(seq 50); do [ -s "$w/port" ] && break; sleep 0.1; done
port=$(cat "$w/port")
[ "$mode" = refuse ] && kill "$spid" && sleep 0.3
sha=$(git -C "$P/srv/r.git" rev-parse main)
e=(PATH="$PATH" HOME="$w/home" RUNNER_TEMP="$w/tmp" GITHUB_WORKSPACE="$w/ws" GITHUB_REPOSITORY=o/r
  GITHUB_REF=refs/heads/main GITHUB_SHA="$sha" GITHUB_EVENT_NAME=push GITHUB_EVENT_PATH="$w/event.json"
  GITHUB_STATE="$w/state" GITHUB_OUTPUT="$w/output" GITHUB_SERVER_URL="http://127.0.0.1:$port"
  "INPUT_GITHUB-SERVER-URL=http://127.0.0.1:$port" INPUT_REPOSITORY=o/r INPUT_TOKEN=dummy-token INPUT_PATH=.
  "INPUT_FETCH-DEPTH=1" "INPUT_PERSIST-CREDENTIALS=true" INPUT_CLEAN=true "INPUT_SPARSE-CHECKOUT-CONE-MODE=true"
  INPUT_LFS=false INPUT_SUBMODULES=false "INPUT_FETCH-TAGS=false" "INPUT_SHOW-PROGRESS=true" "INPUT_SET-SAFE-DIRECTORY=true"
  "INPUT_SSH-STRICT=true" INPUT_SSH-USER=git)
[ "$low" = none ] || e+=(GIT_HTTP_LOW_SPEED_LIMIT=1000 GIT_HTTP_LOW_SPEED_TIME="$low")
s=$(date +%s.%N)
env -i "${e[@]}" timeout "$cap" node "$S/real/index.js" >"$w/out" 2>&1
rc=$?
echo "=== actions/checkout v7, mode=$mode stalls=$count low=$low cap=${cap}s: rc=$rc in $(awk -v a="$s" -v b="$(date +%s.%N)" 'BEGIN{printf "%.1f", b-a}') s; big present: $([ -f "$w/ws/big" ] && echo yes || echo no)"
grep -vE "^hint|submodule foreach|includeIf" "$w/out" | grep -nE "fetch|fatal|error|Waiting|HEAD|unable" | cut -c1-220
grep -c dummy-token "$w/out" | sed 's/^/lines showing the token: /'
kill "$spid" 2>/dev/null
rm -rf "$w"
