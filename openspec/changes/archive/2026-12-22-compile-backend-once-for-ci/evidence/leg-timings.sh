#!/usr/bin/env bash
# HEL-2210 measurement: per backend leg, where the "Compile and test" time goes.
# Usage: leg-timings.sh <run-id> [attempt]   -> TSV rows on stdout
# Columns: run attempt leg conclusion step_start test_compile_n compile_s(step start->first test) tests_s(Run completed) step_s(step start->end) end_kind
# Reads only milestone lines; never prints log content (env blocks included).
set -u
run="$1"; att="${2:-}"
repo="$(gh repo view --json nameWithOwner -q .nameWithOwner)"
if [ -n "$att" ]; then
  jobs="$(gh api "repos/$repo/actions/runs/$run/attempts/$att/jobs?per_page=100" -q '.jobs[] | select(.name|startswith("backend (")) | [.id,.name,.conclusion]|@tsv')"
else
  att="$(gh api "repos/$repo/actions/runs/$run" -q .run_attempt)"
  jobs="$(gh api "repos/$repo/actions/runs/$run/attempts/$att/jobs?per_page=100" -q '.jobs[] | select(.name|startswith("backend (")) | [.id,.name,.conclusion]|@tsv')"
fi
tok="$(gh auth token)"
ts() { date -u -d "$1" +%s 2>/dev/null; }
while IFS=$'\t' read -r id name concl; do
  [ -n "$id" ] || continue
  leg="${name#backend (}"; leg="${leg%)}"
  m="$(curl -sL -H "Authorization: Bearer $tok" "https://api.github.com/repos/$repo/actions/jobs/$id/logs" \
    | sed 's/\x1b\[[0-9;?]*[A-Za-z]//g' \
    | grep -a -E 'ci-sbt: mode=server .*deadline|compiling [0-9]+ Scala sources? to .*/test-classes|\[info\] [A-Za-z0-9]+(Spec|Test|Suite):|Run completed in|\[success\] elapsed time: [0-9]+ s \(|deadline [0-9]+s exceeded|\[error\] \(Test / testFull\)' \
    | awk '/ci-sbt: mode/ && !a {print; a=1; next} /test-classes/ && !b {print; b=1; next} /(Spec|Test|Suite):$/ && !c {print; c=1; next} /Run completed|elapsed time|exceeded|testFull\)/ {print}')"
  start="$(printf '%s\n' "$m" | grep -m1 'ci-sbt: mode' | cut -c1-27)"
  tc="$(printf '%s\n' "$m" | grep -m1 'test-classes' | sed -E 's/.*compiling ([0-9]+) .*/\1/')"
  first="$(printf '%s\n' "$m" | grep -m1 -E '(Spec|Test|Suite):$' | cut -c1-27)"
  rc="$(printf '%s\n' "$m" | grep -m1 'Run completed' | sed -E 's/.*Run completed in (.*)\./\1/')"
  rcs="$(printf '%s' "$rc" | awk '{s=0; for(i=1;i<=NF;i++){if($(i+1)~/^minute/)s+=$i*60; if($(i+1)~/^second/)s+=$i} print s}')"
  endl="$(printf '%s\n' "$m" | grep -E 'elapsed time: [0-9]+ s \(|exceeded|testFull\)' | tail -1)"
  end="$(printf '%s' "$endl" | cut -c1-27)"
  kind="ok"; case "$endl" in *exceeded*) kind="DEADLINE" ;; *testFull*) kind="error" ;; esac
  s0="$(ts "$start")"; s1="$(ts "$first")"; s2="$(ts "$end")"
  cs=""; ss=""
  [ -n "$s0" ] && [ -n "$s1" ] && cs=$((s1 - s0))
  [ -n "$s0" ] && [ -n "$s2" ] && ss=$((s2 - s0))
  printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$run" "$att" "$leg" "$concl" "${start:0:19}" "${tc:-0}" "$cs" "${rcs:-}" "$ss" "$kind"
done <<< "$jobs"
