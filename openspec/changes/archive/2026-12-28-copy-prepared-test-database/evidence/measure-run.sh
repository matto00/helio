#!/bin/bash
# usage: measure.sh <label> <worktree> <class>... : one timed testOnly run, two test JVMs, the trial's settings.
L=$1; W=$2; shift 2
M=/home/matt/Development/helio/.concertino/scratch/HEL-2301/measure
O=$M/$L; mkdir -p "$O/junit"
rm -f "$O/stop"
cd "$W/backend" || exit 1
export SBT_OPTS=-J-Xmx6g HELIO_TEST_JVM_XMX=2g HEL924_TEST_GROUP_COUNT=2 HEL924_TEST_GROUP_CONCURRENCY=2
nice -n 19 sbt -J-Xmx6g shutdown > "$O/shutdown.txt" 2>&1
nice -n 19 sbt -J-Xmx6g Test/compile > "$O/compile.txt" 2>&1 || { echo compile failed; exit 1; }
find target -type d -name test-reports -prune -exec rm -rf {} +
python3 -I "$M/sample.py" "$W/backend" "$O/samples.tsv" "$O/stop" &
sleep 1
start=$(date +%s.%N)
nice -n 19 sbt -J-Xmx6g "testOnly $*" > "$O/output.txt" 2>&1
rc=$?
end=$(date +%s.%N)
sleep 1
touch "$O/stop"
wait
echo "rc=$rc start=$start end=$end wall=$(echo "$end - $start" | bc)" > "$O/wall.txt"
find target -type d -name test-reports -exec sh -c 'cp -p "$1"/*.xml "$2"/' _ {} "$O/junit" \;
nice -n 19 sbt -J-Xmx6g shutdown >> "$O/shutdown.txt" 2>&1
echo "$L $(cat "$O/wall.txt") junit=$(ls "$O/junit" | wc -l) :: $(grep -a 'Tests: succeeded' "$O/output.txt" | tail -1)"
awk -F'\t' '$1=="jvm" && $5!="mine"{if(!($3 in a)){a[$3]=$6; w[$3]=$5} b[$3]=$6} END{n=0; for(p in a){n++; print "  other test JVM", p, w[p], "cpu s during run:", b[p]-a[p]} print "  other test JVMs:", n}' "$O/samples.tsv"
