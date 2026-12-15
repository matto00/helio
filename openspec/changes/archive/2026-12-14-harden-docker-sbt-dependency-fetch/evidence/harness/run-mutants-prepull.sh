#!/usr/bin/env bash
# HEL-2142 mutation run for scripts/docker-prepull-base-images.sh: one sed-mutated copy per guard (scratch dir only), run
# through scripts/docker-prepull-base-images.selftest.sh. A mutant that changed nothing is VACUOUS and fails the run.
#   run-mutants-prepull.sh [SCRATCH_DIR]
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
scripts="$(cd "$here/../../../../../../scripts" && pwd)"
scratch="${1:-/home/matt/Development/helio/.concertino/scratch/HEL-2142/mutants-prepull}"
mkdir -p "$scratch"
real="$scripts/docker-prepull-base-images.sh"
bad=0

run_one() { # run_one <label> <sed-expression or ->
  local label="$1" expr="$2" file="$scratch/$1.sh"
  if [ "$expr" = "-" ]; then cp "$real" "$file"; else sed -E "$expr" "$real" >"$file"; fi
  if [ "$expr" != "-" ] && cmp -s "$real" "$file"; then
    echo "=== $label: VACUOUS (the sed expression changed nothing)"
    bad=$((bad + 1))
    return
  fi
  out="$(bash "$scripts/docker-prepull-base-images.selftest.sh" "$file" 2>&1)"
  rc=$?
  echo "=== $label: selftest exit $rc"
  printf '%s\n' "$out" | grep -E '^FAIL|selftest: '
  if [ "$expr" = "-" ]; then [ "$rc" -eq 0 ] || bad=$((bad + 1)); else [ "$rc" -ne 0 ] || bad=$((bad + 1)); fi
}

run_one control -
run_one retry-removed 's/^attempts="\$\{PREPULL_ATTEMPTS:-3\}"/attempts=1/'
run_one backoff-removed 's/^      "\$sleep_cmd" .*/      :/'
run_one backoff-not-doubling 's/\(1 << \(attempt - 2\)\)/1/'
run_one pull-bound-removed 's/timeout --kill-after="\$kill_after" "\$pull_bound" "\$docker_cmd"/"$docker_cmd"/'
run_one default-bound-changed 's/PREPULL_PULL_BOUND:-45/PREPULL_PULL_BOUND:-900/'
run_one registry-ignored 's/^registry="\$\{BASE_REGISTRY:-\}"/registry=""/'
run_one failure-not-reported 's/^    echo "docker pull .*/    :/'

echo "=== mutation run: $([ "$bad" -eq 0 ] && echo 'every mutant went red, the control stayed green' || echo "PROBLEM: $bad run(s) did not behave as required")"
exit "$bad"
