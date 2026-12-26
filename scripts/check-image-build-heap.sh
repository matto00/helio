#!/usr/bin/env bash
# Check on the backend image's build log (HEL-2278), run by the CI docker-image job after `docker build`.
#
#   check-image-build-heap.sh <build-log> [docker-sbt-update.sh]
#
# Fails (exit 1) when:
#   (a) the `update` or the `assembly` sbt step shows no `Heap Max Capacity:` line, or any such line is not the
#       `heap_max` of docker-sbt-update.sh: the setting did not take effect. The steps are told apart by the line
#       docker-sbt-update.sh prints before `assembly`; counting lines would not do, `update` alone prints two;
#   (b) sbt warned that more than half of a 10 s window `were spent in GC`: the heap is getting tight. On main that
#       warning appeared two merges before the build ran out of memory.
# It also fails when it cannot read the log or the configured heap. Every failure is reported. Patterns are not anchored
# to the line start, because BuildKit prefixes each line (`#21 65.08 ...`). A layer-cached build prints no heap lines.
# Self-test: scripts/docker-sbt-update.selftest.sh.
set -uo pipefail

log="${1:-}"
source_script="${2:-$(dirname "${BASH_SOURCE[0]}")/docker-sbt-update.sh}"
where="scripts/docker-sbt-update.sh"

if [ -z "$log" ] || [ ! -r "$log" ]; then
  echo "ERROR: cannot read the build log '$log' (usage: check-image-build-heap.sh <build-log>)" >&2
  exit 1
fi
# the JVM prints the unit in upper case
expected="$(sed -n 's/^heap_max=\([0-9][0-9]*[kKmMgG]\)$/\1/p' "$source_script" | tr '[:lower:]' '[:upper:]')"
if [ -z "$expected" ] || [ "$(wc -l <<<"$expected")" -ne 1 ]; then
  echo "ERROR: cannot read heap_max from $source_script (expected one line 'heap_max=<number><unit>')" >&2
  exit 1
fi

failed=0
heaps="$(grep -ao 'Heap Max Capacity: [0-9A-Za-z.]*' "$log" | sed 's/.*: //')"
count="$(grep -c . <<<"$heaps")"
marker='docker-sbt-update: starting assembly' # echoed by docker-sbt-update.sh just before `sbt assembly`
start="$(grep -an -m1 "$marker" "$log" | cut -d: -f1)"
if [ -z "$start" ]; then
  echo "ERROR: no '$marker' line in the log, so the two sbt steps cannot be told apart (a layer-cached build?)." >&2
  failed=1
else
  # `grep -c` reads all its input: an early-exiting grep can SIGPIPE the reader, which pipefail would report
  if [ "$(head -n "$start" "$log" | grep -ac 'Heap Max Capacity:')" -eq 0 ]; then
    echo "ERROR: the update step shows no 'Heap Max Capacity' line: heap_max in $where is not shown to take effect." >&2
    failed=1
  fi
  if [ "$(tail -n "+$start" "$log" | grep -ac 'Heap Max Capacity:')" -eq 0 ]; then
    echo "ERROR: the assembly step shows no 'Heap Max Capacity' line: heap_max in $where is not shown to take effect." >&2
    failed=1
  fi
fi
others="$(grep . <<<"$heaps" | grep -vx "$expected" | sort -u | tr '\n' ' ' | sed 's/ $//')"
if [ -n "$others" ]; then
  echo "ERROR: an sbt step got a maximum heap of $others, not $expected: heap_max in $where did not take effect." >&2
  failed=1
fi
gc_warnings="$(grep -ac 'were spent in GC' "$log")"
if [ "$gc_warnings" -gt 0 ]; then
  echo "ERROR: sbt spent more than half of a 10 s window in garbage collection ($gc_warnings warning(s)): the image build's heap is getting tight. Measure again and raise heap_max in $where." >&2
  grep -a -m1 'were spent in GC' "$log" >&2
  failed=1
fi

if [ "$failed" -ne 0 ]; then exit 1; fi
echo "image build heap OK: both sbt steps show a $expected maximum heap ($count line(s)), no GC warning"
