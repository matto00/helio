#!/usr/bin/env bash
# HEL-2267: per-phase profile of the backend jobs of one CI run (adapted from HEL-2210's profile-run.sh).
# Usage: profile-run.sh <run-id> <attempt> <junit-root>   (reports in <junit-root>/<run-id>/<leg>/, from fetch-junit.sh)
# setup = job start -> dependency-cache restore; sbt_boot = sbt start -> first suite line (a leg compiles nothing);
# test_run = ScalaTest "Run completed in"; step = the whole "Compile and test" step. Prints milestone numbers only, no log text.
set -u
run="$1"; att="$2"; junit="$3"; R=repos/matto00/helio
ts() { date -u -d "$1" +%s; }
echo "# run $run attempt $att"
printf 'job\tconclusion\tsetup_s\tsbt_boot_s\ttest_run_s\tstep_s\tjob_s\ttests_succeeded\tcompile_lines\n'
gh api --paginate "$R/actions/runs/$run/attempts/$att/jobs?per_page=100" \
  -q '.jobs[]|select(.name=="backend-compile" or (.name|test("^backend \\(")))|[.id,.name,.conclusion,.started_at,.completed_at]|@tsv' | sort -k2 -t$'\t' |
while IFS=$'\t' read -r id name concl js je; do
  steps="$(gh api "$R/actions/jobs/$id" -q '.steps[]|[.name,.started_at,.completed_at]|@tsv')"
  cache="$(printf '%s\n' "$steps" | awk -F'\t' '$1 ~ /^Restore sbt dependency cache/{print $2; exit}')"
  step="$(printf '%s\n' "$steps" | awk -F'\t' '$1=="Compile and test" || $1 ~ /^Compile \(main/{print $2"\t"$3; exit}')"
  m="$(gh api "$R/actions/jobs/$id/logs" --allow-escape-sequences | sed 's/\x1b\[[0-9;?]*[A-Za-z]//g' |
    grep -a -E 'ci-sbt: mode=server .*deadline|compiling [0-9]+ Scala|\[info\] [A-Za-z0-9]+(Spec|Test|Suite):$|Run completed in|Tests: succeeded [0-9]+')"
  boot="$(printf '%s\n' "$m" | grep -m1 'ci-sbt: mode' | cut -c1-27)"
  first="$(printf '%s\n' "$m" | grep -m1 -E '(Spec|Test|Suite):$' | cut -c1-27)"
  rcs="$(printf '%s\n' "$m" | sed -n 's/.*Run completed in \(.*\)\./\1/p' | awk '{s=0; for(i=1;i<=NF;i++){if($(i+1)~/^minute/)s+=$i*60; if($(i+1)~/^second/)s+=$i} t+=s} END{if(NR)print t}')"
  tests="$(printf '%s\n' "$m" | grep -oE 'Tests: succeeded [0-9]+' | awk '{t+=$3} END{if(NR)print t}')"
  b=-; [ -n "$first" ] && b=$(( $(ts "$first") - $(ts "$boot") ))
  printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$name" "$concl" $(( $(ts "$cache") - $(ts "$js") )) "$b" "${rcs:--}" \
    $(( $(ts "${step#*$'\t'}") - $(ts "${step%$'\t'*}") )) $(( $(ts "$je") - $(ts "$js") )) "${tests:--}" "$(printf '%s\n' "$m" | grep -c 'compiling')"
done
echo "# suites and tests per leg (fresh JUnit reports)"
attrs() { grep -h -o '<testsuite [^>]*' "$@"; }
for d in "$junit/$run"/*/; do
  printf 'leg %s\tsuites=%s\ttests=%s\n' "$(basename "$d")" "$(ls "$d" | wc -l)" "$(attrs "$d"/*.xml | sed 's/.* tests="\([0-9]*\)".*/\1/' | awk '{s+=$1} END{print s}')"
done
printf 'total\tsuites=%s\tdistinct=%s\ttests=%s\n' "$(ls "$junit/$run"/*/*.xml | wc -l)" "$(ls "$junit/$run"/* | grep '\.xml$' | sort -u | wc -l)" \
  "$(attrs "$junit/$run"/*/*.xml | sed 's/.* tests="\([0-9]*\)".*/\1/' | awk '{s+=$1} END{print s}')"
echo "# suites found on more than one leg (none expected)"
ls "$junit/$run"/* | grep '\.xml$' | sort | uniq -d
echo "# 20 slowest suites (JUnit seconds)"
attrs "$junit/$run"/*/*.xml | sed 's/.* name="\([^"]*\)".*/\1 &/; s/^\([^ ]*\) .* time="\([0-9.]*\)".*/\2\t\1/' | sort -rn | head -20
