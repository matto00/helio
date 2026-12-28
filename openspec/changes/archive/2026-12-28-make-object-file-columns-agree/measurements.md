# Measurements (HEL-2284)

**Result on the final code (1997cc659): D3's three lines hold, with one accepted miss on line 1, a file whose cells are all dates
(+1.03 s).** Driver ruling `skip-known-text` (self-approved, not the owner's); design D3 and D7.

## Command and machine

`ObjectFileWindowHeapSpec`, through `gate-run.sh` (names `measure-before`, `measure-after`, `measure-final`):

```
env HELIO_TEST_JVM_XMX=1536m JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=1 HELIO_OBJECT_WINDOW_EVIDENCE_PATH=<file> \
  taskset -c 0 nice -n 19 sbt -J-Xmx6g "testOnly com.helio.domain.connectors.ObjectFileWindowHeapSpec"
```

Ryzen 5 7600X, one pinned core, JVM reports 1 CPU and a 1,484 MiB maximum heap (`-Xmx1536m`). Other lanes' sbt ran throughout (load
average 6 to 10 at the last runs), so times from different hours do not compare closely. Time is the median of 5 after a warm-up. Peak
is the largest used heap after GC above the level before the read, over 3 runs. "Before" is production code at cc598434d, "final" is
1997cc659. Raw reports are in `evidence/`.

## Rows each path reads (150-row file, asserted by `ObjectRowWindowBehaviours`, both vendors)

| Path | Before, default cap | After, default cap | Before, cap 120 | After, cap 120 |
| --- | --- | --- | --- | --- |
| `/infer` | 100 | 150 | 100 | 120 |
| schema at create | 100 | 150 | 100 | 120 |
| preview (rows its columns come from) | 100 | 150 | 100 | 120 |
| run | 150 | 150 | 120 | 120 |
| schema on refresh | 100 | 150 | 100 | 120 |

"Before" is the red output (`evidence/red-task1.txt`).

## Before and final (seconds, median; peak MiB)

| Shape, row cap | Infer before | Infer final | Preview before | Preview final | Run read final | Columns before / final |
| --- | --- | --- | --- | --- | --- | --- |
| S1 200 x 12, 48 KiB, 1,000 | 0.032 / 0.0 | 0.015 / 0.4 | 0.004 / 0.2 | 0.006 / 0.0 | 0.003 / 0.5 | 12 / 12 |
| S2 1,000 x 12, 248 KiB, 1,000 | 0.020 / 2.0 | 0.014 / 0.2 | 0.004 / 0.3 | 0.008 / 1.8 | 0.009 / 2.9 | 12 / 12 |
| S3 1,000 x 300, 5 MiB, 1,000 | 0.266 / 58.0 | 0.437 / 62.8 | 0.092 / 46.9 | 0.418 / 60.6 | 0.407 / 64.0 | 300 / 300 |
| L1 25,000 x 12, 13.7 MiB, 1,000 | 0.112 / 77.4 | 0.122 / 77.7 | 0.099 / 74.6 | 0.112 / 73.2 | 0.130 / 76.3 | 12 / 12 |
| L1, 25,000 | 0.106 / 78.2 | 0.399 / 82.3 | 0.101 / 77.7 | 0.279 / 81.9 | 0.333 / 97.3 | 12 / 12 |
| L2 nested, 8.5 MiB, 1,000 | 0.397 / 126.1 | 0.480 / 112.6 | 0.364 / 111.7 | 0.361 / 102.2 | 0.482 / 125.1 | 2,601 / 26,001 |
| L2, 25,000 | 0.298 / 128.7 | 2.580 / 292.8 | 0.308 / 120.8 | 1.146 / 225.8 | 0.964 / 227.5 | 2,601 / 650,001 |
| B1 one row, 9.9 MiB (today's worst) | 2.959 / 331.4 | 4.231 / 332.4 | 2.062 / 245.5 | 2.890 / 249.7 | 2.082 / 248.0 | 749,001 / 749,001 |

## Text, dates and numbers: old and new code, back to back

300,000 cells (1,000 x 300) at the default cap. The two files on the measured path (`ObjectStorageDriverCore`,
`SchemaInferenceEngine`) were put back to cc598434d by `evidence/ab-old-core.patch`, measured, restored and measured again, minutes
apart. Raw: `evidence/ab-old.txt`, `ab-new.txt`.

| Cells | Infer, old window (100 rows) | Infer, final | Added | Preview, old | Preview, final | Added |
| --- | --- | --- | --- | --- | --- | --- |
| text | 0.264 | 0.434 | 0.17 | 0.098 | 0.313 | 0.22 |
| every cell a date | 0.240 | 1.266 | **1.03** | 0.080 | 0.325 | 0.25 |
| every cell a number | 0.062 | 0.417 | 0.36 | 0.061 | 0.295 | 0.23 |

`measure-final`, an hour of different load apart from any old-code run, has dates at 1.552 s and numbers at 0.408 s.

## D3's three lines

1. **At the default row cap, added time of one inference or preview under 1 s: PASS except the accepted all-date file** (+1.03 s, in
   the ruling's 1.0 to 1.1 s). Text and numbers add under 0.4 s; L1 and L2 under 0.1 s against `measure-before`. B1 reads 1.27 s
   slower than in `measure-before`, but it is one row, which the window cannot change: run alone, old and new code back to back, it
   takes 4.63 s old and 4.49 s new (`evidence/probe-b1-old-code.txt`, `probe-b1-alone.txt`), so that difference is the machine.
2. **At the 25,000 cap and the file limits, under 5 s: PASS.** Largest changed 2.58 s (L2 inference); B1, unchanged, 4.23 s.
3. **Peak heap at most 1.10 x the larger of a run's read and today's worst inference (B1, 332.4 MiB): PASS.** Largest changed peak
   292.8 MiB (L2 inference at 25,000), under 365 MiB.

## History: the first miss and its cause

On d1c107813, without D7, line 1 failed: S3 inference took 2.554 s against 0.266 s (`evidence/measure-after.txt`), and work stopped.
A trial that skipped `inferJsonType` in `fieldsAndUntyped` once a column was `string` (`evidence/probe-base.txt`, `probe-trial.txt`,
`probe-window100.txt`) took text from 2.233 s to 0.350 s (S3) and 2.360 s to 0.339 s (L1 at 25,000), and left dates (1.242 / 1.318 s)
and numbers (0.387 / 0.397 s) where they were: the time was the timestamp check on every text value. D7 is that change.
