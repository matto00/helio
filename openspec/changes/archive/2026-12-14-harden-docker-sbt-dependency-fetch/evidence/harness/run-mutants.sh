#!/usr/bin/env bash
# HEL-2142 mutation run: builds one mutated copy of scripts/docker-sbt-update.sh per guard (in a scratch directory, the
# repository copy is never touched), runs scripts/docker-sbt-update.selftest.sh against each, and prints which checks
# went red. A mutant that changed nothing is reported as VACUOUS and fails the run. The unmodified script is the control.
#
#   run-mutants.sh [SCRATCH_DIR]
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
scripts="$(cd "$here/../../../../../../scripts" && pwd)"
scratch="${1:-/home/matt/Development/helio/.concertino/scratch/HEL-2142/mutants}"
mkdir -p "$scratch"
real="$scripts/docker-sbt-update.sh"
bad=0

run_one() { # run_one <label> <sed-expression or ->
  local label="$1" expr="$2" file="$scratch/$1.sh"
  if [ "$expr" = "-" ]; then cp "$real" "$file"; else sed -E "$expr" "$real" >"$file"; fi
  if [ "$expr" != "-" ] && cmp -s "$real" "$file"; then
    echo "=== $label: VACUOUS (the sed expression changed nothing)"
    bad=$((bad + 1))
    return
  fi
  out="$(bash "$scripts/docker-sbt-update.selftest.sh" "$file" 2>&1)"
  rc=$?
  echo "=== $label: selftest exit $rc"
  printf '%s\n' "$out" | grep -E '^FAIL|selftest: '
  if [ "$expr" = "-" ]; then
    [ "$rc" -eq 0 ] || bad=$((bad + 1))
  else
    [ "$rc" -ne 0 ] || bad=$((bad + 1))
  fi
}

run_one control -
run_one retry-removed 's/^attempts="\$\{SBT_UPDATE_ATTEMPTS:-3\}"/attempts=1/'
run_one backoff-removed 's/^    "\$sleep_cmd" .*/    :/'
run_one backoff-not-doubling 's/\(1 << \(attempt - 2\)\)/1/'
run_one attempt-bound-removed 's/timeout --kill-after="\$kill_after" "\$attempt_bound" "\$sbt_cmd"/"$sbt_cmd"/'
run_one kill-not-group-wide 's/timeout --kill-after=/timeout --foreground --kill-after=/'
run_one list-switch-removed 's/if \(\(attempt % 2 == 1\)\); then/if true; then/'
run_one launcher-assertion-removed 's/if \[ -e "\$launcher_marker" \]; then/if false; then/'
run_one read-timeout-removed 's/ -Dsun.net.client.defaultReadTimeout=\$read_ms//'
run_one connect-timeout-removed 's/ -Dsun.net.client.defaultConnectTimeout=\$connect_ms//'
run_one assembly-ignores-winning-list 's#sbt_opts_for "\$\(cat "\$state_file"\)"#sbt_opts_for "$repo_dir/docker-sbt-repositories.txt"#'
run_one attempt-report-removed 's/^  echo "sbt update attempt .*/  :/'
run_one sbt-opts-accumulate 's/ \$base_opts"/ ${SBT_OPTS:-}"/'
run_one default-attempt-bound-changed 's/SBT_UPDATE_ATTEMPT_BOUND:-180/SBT_UPDATE_ATTEMPT_BOUND:-900/'

echo "=== mutation run: $([ "$bad" -eq 0 ] && echo 'every mutant went red, the control stayed green' || echo "PROBLEM: $bad run(s) did not behave as required")"
exit "$bad"
