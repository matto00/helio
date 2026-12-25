#!/usr/bin/env bash
# HEL-2267: fetch the backend JUnit artifacts and step windows of one CI run (attempt 1). Usage: fetch-junit.sh <scratch> <extract-fresh-junit.py> <run>...
# Prints one TSV row per leg: run leg conclusion step_s cpu; reports land in <scratch>/junit/<run>/<leg>/.
set -u
S="$1"; EX="$2"; shift 2
R=repos/matto00/helio
for run in "$@"; do
  gh api "$R/actions/runs/$run/attempts/1/jobs?per_page=100" --paginate -q '.jobs[]|select(.name|test("^backend \\("))|[.name,.conclusion]+(.steps[]|select(.name=="Compile and test")|[.started_at,.completed_at,(((.completed_at|fromdate)-(.started_at|fromdate))|tostring)])|@tsv' > "$S/win-$run.tsv"
  gh api "$R/actions/runs/$run/artifacts?per_page=100" --paginate -q '.artifacts[]|select(.name|startswith("backend-junit"))|[.name,.id]|@tsv' > "$S/art-$run.tsv"
  while IFS=$'\t' read -r name concl st en secs; do
    leg="${name#backend (}"; leg="${leg%)}"
    printf '%s\t%s\t%s\t%s\n' "$run" "$leg" "$concl" "$secs"
    out="$S/junit/$run/$leg"; [ -d "$out" ] && continue
    aid="$(awk -F'\t' -v n="backend-junit-reports-shard-$leg" '$1==n{print $2; exit}' "$S/art-$run.tsv")"
    zip="$S/zips/$run-$leg.zip"
    gh api "$R/actions/artifacts/$aid/zip" > "$zip" || { echo "$run $leg download failed" >&2; continue; }
    python3 -I "$EX" "$zip" "$st" "$en" "$out"
  done < "$S/win-$run.tsv"
done
