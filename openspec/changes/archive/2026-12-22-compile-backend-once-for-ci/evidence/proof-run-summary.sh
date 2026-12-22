#!/usr/bin/env bash
# HEL-2210 proof evidence for ONE CI run: step times from the jobs API (never log content), plus milestone lines only
# from the backend job logs (heap proof, compiled-source counts, hand-off costs, ScalaTest wall time).
# Usage: proof-run-summary.sh <run-id> [attempt]
# Columns (steps): job<TAB>step<TAB>conclusion<TAB>seconds. The leg "Compile and test" seconds are the number the 840 s
# deadline and the 720 s headroom rule apply to.
set -u
run="$1"; att="${2:-}"
repo="$(gh repo view --json nameWithOwner -q .nameWithOwner)"
[ -n "$att" ] || att="$(gh api "repos/$repo/actions/runs/$run" -q .run_attempt)"
tok="$(gh auth token)"
ts() { date -u -d "$1" +%s; }
echo "# run $run attempt $att"
echo "# job	step	conclusion	seconds"
gh api "repos/$repo/actions/runs/$run/attempts/$att/jobs?per_page=100" \
  -q '.jobs[]|select(.name=="backend-compile" or (.name|startswith("backend (")))|[.id,.name,.started_at,.completed_at,.conclusion]|@tsv' |
sort -t$'\t' -k2 |
while IFS=$'\t' read -r id name js je jc; do
  printf '%s\t(job total)\t%s\t%s\n' "$name" "$jc" "$(( $(ts "$je") - $(ts "$js") ))"
  gh api "repos/$repo/actions/jobs/$id" -q '.steps[]|select(.name|test("^(Restore sbt dependency|Restore backend compile|Prune restored|Compile|Pack the|Upload the compile|Download the|Unpack the|Warn if|Selftest sbt|Upload backend JUnit)"))|[.name,.conclusion,.started_at,.completed_at]|@tsv' |
  while IFS=$'\t' read -r sn sc s0 s1; do
    printf '%s\t%s\t%s\t%s\n' "$name" "$sn" "$sc" "$(( $(ts "$s1") - $(ts "$s0") ))"
  done
  echo "# milestones: $name"
  curl -sL -H "Authorization: Bearer $tok" "https://api.github.com/repos/$repo/actions/jobs/$id/logs" |
    sed 's/\x1b\[[0-9;?]*[A-Za-z]//g' |
    grep -a -E 'ans: Long = |compiling [0-9]+ Scala sources? to .*/(test-)?classes|Run completed in|Tests: succeeded|ci-backend-compiled: |::warning::ci-backend-compiled|ci-sbt: mode=server .*java|\[success\] elapsed time: [0-9]+ s|deadline [0-9]+s exceeded' |
    sed -E 's#^[0-9T:.Z-]+ ##; s#/home/runner/work/helio/helio/##' | cut -c1-230
done
