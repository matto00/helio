#!/usr/bin/env bash
# Fetch JUnit artifacts + step windows for the sampled main runs. Output under $S/junit/<run>/<leg>/
set -u
S=/home/matt/Development/helio/.concertino/scratch/HEL-2210
EX=/home/matt/Development/helio/.claude/worktrees/task/backend-ci-recompile-time/HEL-2210/backend/project/extract-fresh-junit.py
repo="$(gh repo view --json nameWithOwner -q .nameWithOwner)"
for shard in 0 1 2 3; do
  [ -s "$S/art$shard.tsv" ] || gh api --paginate "repos/$repo/actions/artifacts?per_page=100&name=backend-junit-reports-shard-$shard" -q '.artifacts[]|[.id,.workflow_run.id,.expired,.created_at,.size_in_bytes]|@tsv' > "$S/art$shard.tsv"
done
while read -r run; do
  att="$(gh api "repos/$repo/actions/runs/$run" -q .run_attempt)"
  gh api "repos/$repo/actions/runs/$run/attempts/$att/jobs?per_page=100" -q '.jobs[]|select(.name|startswith("backend ("))|.name as $n|.steps[]|select(.name=="Compile and test")|[$n,.started_at,.completed_at]|@tsv' > "$S/win-$run.tsv"
  for shard in 0 1 2 3; do
    out="$S/junit/$run/$shard"
    [ -d "$out" ] && continue
    aid="$(awk -F'\t' -v r="$run" '$2==r && $3=="false"{print $1; exit}' "$S/art$shard.tsv")"
    [ -n "$aid" ] || { echo "$run $shard no-artifact"; continue; }
    zip="$S/zips/$run-$shard.zip"; mkdir -p "$S/zips"
    gh api "repos/$repo/actions/artifacts/$aid/zip" > "$zip" 2>/dev/null || { echo "$run $shard dl-fail"; continue; }
    w="$(grep -F "backend ($shard)" "$S/win-$run.tsv" | head -1)"
    st="$(printf '%s' "$w" | cut -f2)"; en="$(printf '%s' "$w" | cut -f3)"
    python3 -I "$EX" "$zip" "$st" "$en" "$out" 2>&1 | tail -1
  done
done < "$S/runs.txt"
