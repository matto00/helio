#!/usr/bin/env bash
# HEL-2210: the "Backend CI timing is profiled from CI logs" profile for ONE CI run.
# Usage: profile-run.sh <run-id> [<junit-root>]   (junit-root/<run-id>/<leg>/TEST-*.xml, from extract-fresh-junit.py)
# Per backend job (legs, and backend-compile when present): per-phase seconds
#   setup        = job start -> the first cache-restore step (checkout, java, sbt install, cache keys)
#   dep_resolve  = "Restore sbt dependency cache" step + sbt boot (ci-sbt start -> "set current project") + hand-off steps
#   compile      = "set current project" -> main-compile line or first test-compile line (0 when nothing compiled)
#   test_compile = test-classes compile line -> first suite line (0 when nothing compiled)
#   test_run     = ScalaTest "Run completed in"
# plus the leg's test count ("Tests: succeeded N"), the 20 slowest suites (JUnit time), and the per-leg suite counts.
# Reads only milestone lines of the logs (never prints log content; env blocks are not touched).
set -u
run="$1"; junit="${2:-}"; att="${3:-}"   # attempt defaults to the run's latest
repo="$(gh repo view --json nameWithOwner -q .nameWithOwner)"
[ -n "$att" ] || att="$(gh api "repos/$repo/actions/runs/$run" -q .run_attempt)"
tok="$(gh auth token)"
ts() { date -u -d "$1" +%s 2>/dev/null; }
echo "# run $run attempt $att"
echo "# job	setup_s	dep_resolve_s	compile_s	test_compile_s	test_run_s	tests_succeeded	sources_compiled(main/test)	job_total_s"
gh api "repos/$repo/actions/runs/$run/attempts/$att/jobs?per_page=100" \
  -q '.jobs[]|select(.name=="backend-compile" or (.name|startswith("backend (")))|[.id,.name,.started_at,.completed_at]|@tsv' |
while IFS=$'\t' read -r id name js je; do
  steps="$(gh api "repos/$repo/actions/jobs/$id" -q '.steps[]|[.name,.started_at,.completed_at]|@tsv')"
  sd() { printf '%s\n' "$steps" | awk -F'\t' -v n="$1" '$1==n{print $2"\t"$3; exit}'; }
  stepdur() { local w; w="$(sd "$1")"; [ -n "$w" ] || { echo 0; return; }; local a b; a="$(ts "$(printf '%s' "$w" | cut -f1)")"; b="$(ts "$(printf '%s' "$w" | cut -f2)")"; echo $((b - a)); }
  m="$(curl -sL -H "Authorization: Bearer $tok" "https://api.github.com/repos/$repo/actions/jobs/$id/logs" |
    sed 's/\x1b\[[0-9;?]*[A-Za-z]//g' |
    grep -a -E 'ci-sbt: mode=server .*deadline|\[info\] set current project|compiling [0-9]+ Scala sources? to .*/classes|compiling [0-9]+ Scala sources? to .*/test-classes|\[info\] [A-Za-z0-9]+(Spec|Test|Suite):|Run completed in|Tests: succeeded [0-9]+|\[success\] elapsed time')"
  t_sbt="$(printf '%s\n' "$m" | grep -m1 'ci-sbt: mode' | cut -c1-27)"
  t_set="$(printf '%s\n' "$m" | grep -m1 'set current project' | cut -c1-27)"
  l_main="$(printf '%s\n' "$m" | grep -m1 -E 'Scala sources? to .*/classes' )"
  l_test="$(printf '%s\n' "$m" | grep -m1 -E 'Scala sources? to .*/test-classes' )"
  t_main="$(printf '%s' "$l_main" | cut -c1-27)"; t_testc="$(printf '%s' "$l_test" | cut -c1-27)"
  n_main="$(printf '%s' "$l_main" | sed -nE 's/.*compiling ([0-9]+) .*/\1/p')"; n_test="$(printf '%s' "$l_test" | sed -nE 's/.*compiling ([0-9]+) .*/\1/p')"
  t_first="$(printf '%s\n' "$m" | grep -m1 -E '(Spec|Test|Suite):$' | cut -c1-27)"
  t_end="$(printf '%s\n' "$m" | grep -E 'elapsed time' | tail -1 | cut -c1-27)"
  rc="$(printf '%s\n' "$m" | grep -m1 'Run completed' | sed -E 's/.*Run completed in (.*)\./\1/')"
  rcs="$(printf '%s' "$rc" | awk '{s=0; for(i=1;i<=NF;i++){if($(i+1)~/^minute/)s+=$i*60; if($(i+1)~/^second/)s+=$i} print s}')"
  tests="$(printf '%s\n' "$m" | grep -m1 -oE 'Tests: succeeded [0-9]+' | grep -oE '[0-9]+')"
  first_cache="$(printf '%s\n' "$steps" | awk -F'\t' '$1 ~ /^Restore sbt dependency cache/{print $2; exit}')"
  setup=""; [ -n "$first_cache" ] && setup=$(( $(ts "$first_cache") - $(ts "$js") ))
  boot=""; [ -n "$t_sbt" ] && [ -n "$t_set" ] && boot=$(( $(ts "$t_set") - $(ts "$t_sbt") ))
  dep=$(( $(stepdur "Restore sbt dependency cache") + ${boot:-0} ))
  comp_end="${t_testc:-$t_first}"; [ -z "$comp_end" ] && comp_end="$t_end"
  comp=""; tcomp=""
  if [ -n "$t_set" ] && [ -n "$comp_end" ]; then comp=$(( $(ts "$comp_end") - $(ts "$t_set") )); fi
  if [ -n "$t_testc" ] && [ -n "$t_first" ]; then tcomp=$(( $(ts "$t_first") - $(ts "$t_testc") )); fi
  [ -z "$t_testc" ] && tcomp=0
  [ -n "$t_testc" ] && [ -n "$comp" ] && comp=$(( $(ts "$t_testc") - $(ts "$t_set") ))
  total=$(( $(ts "$je") - $(ts "$js") ))
  printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s/%s\t%s\n' "$name" "${setup:-}" "$dep" "${comp:-}" "${tcomp:-}" "${rcs:-}" "${tests:-}" "${n_main:-0}" "${n_test:-0}" "$total"
done
if [ -n "$junit" ] && [ -d "$junit/$run" ]; then
  echo "# per-leg suite counts (fresh JUnit reports) and total tests"
  for leg in 0 1 2 3; do
    d="$junit/$run/$leg"
    printf 'leg %s\tsuites=%s\ttests=%s\n' "$leg" "$(ls "$d"/TEST-*.xml | wc -l)" "$(grep -h -o '<testsuite [^>]*' "$d"/TEST-*.xml | grep -o ' tests="[0-9]*"' | grep -o '[0-9]*' | awk '{s+=$1} END{print s}')"
  done
  echo "# 20 slowest suites (JUnit seconds, whole run)"
  grep -h -o '<testsuite [^>]*' "$junit/$run"/*/TEST-*.xml |
    awk '{n="";t=""; if (match($0,/ name="[^"]*"/)) n=substr($0,RSTART+7,RLENGTH-8); if (match($0,/ time="[^"]*"/)) t=substr($0,RSTART+7,RLENGTH-8); print t"\t"n}' |
    sort -rn | head -20
fi
