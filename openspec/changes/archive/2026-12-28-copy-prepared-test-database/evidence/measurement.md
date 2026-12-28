# HEL-2301 measurement (task 4.2)

Same machine (6c/12t), the 118 classes of CI shard 0 of 12 on the merge base (`measure-classes.txt`), two test JVMs, 2 GB
each. "today" is a detached worktree of the merge base `6c2a8d73f`; "new" is commit `624178985`. Run with `testOnly` and
the explicit class list (`measure-run.sh`), so both sides run the same classes although the change adds spec files. All
runs passed: 979 succeeded, 1 cancelled, in every run. 70 of the classes use a database, 64 of them on a copy.

## Result (two pairs, today/new/today/new, equal background load; `measurement-equal-load.md`)

| seconds, mean of two runs | today | new | saved | per pair |
|---|---|---|---|---|
| setup, database classes | 72.3 | 35.5 | 36.8 (50.9%) | 50.3%, 51.6% |
| test time, all classes | 182.8 | 184.7 | -1.9 | |
| net: setup + test, all classes | 257.8 | 222.9 | 34.9 (13.5%) | 12.4%, 14.8% |
| wall time of `sbt testOnly` | 185.7 | 168.5 | 17.2 (9.3%) | 8.7%, 9.8% |

The net saving is 48% of the database classes' setup time today. Median setup of a copied class: 0.98 s to 0.38 s.

## The first set, which had uneven load (`measurement-first-set.md`)

The first four runs that counted gave the same setup saving (48.9%) but **a net saving of only 1.3 s (0.5%)**, because
test time rose by 35 s, 23 s of it in `DraftPreviewHeapSpec`. Its two "new" runs were the two with the most background
load (another lane's server used 52 and 54 CPU seconds during them, under 1 s during the "today" runs; mean load 8.3 and
10.3 against 6.8 and 6.2). Five earlier or partial attempts were discarded because another lane was running tests.

## `DraftPreviewHeapSpec`

- **Alone, three runs per mode:** today 85.8 to 94.3 s (mean 89.3), new 83.9 to 96.4 s (mean 88.2). No difference.
- **Inside the shard at comparable load:** 114.3 against 113.5 s, 104.2 against 103.4 s, and with GC logging 115.9 against
  112.5 s.
- **Why its time moves:** it forces 966 `System.gc()` full collections, about 50 s of its run. With GC logging both modes
  made exactly 966, with 50.3 s and 48.9 s of pause and the same median live heap (185 and 184 MB). Its time follows the
  load on the machine, not the mode (`measurement-heap-cause.txt`). The rise seen in the trial did not reproduce at equal
  load; the trial did not record load, so its cause there is inferred, not shown.

## Disk

The prepared folder is 47.2 MB per test JVM. The peak rise of `/tmp` use during a run was about 170 MB today and 220 to
250 MB new, in the equal-load pairs. `/tmp` is shared with other lanes, so these are approximate (one first-set run shows a
5.9 GB spike that lasted one sample). No prepared folder was left after the full suite.

## Not measured, and what follows

- CI saving is **not** measured. The ticket's "about 400 s per CI run" stays an unconfirmed estimate.
- After the merge, re-measure `backend/project/test-suite-weights.tsv` and `backend/project/test-suite-setup.tsv` from CI
  runs; group counts are unchanged.
- A class run alone now pays for one build of the prepared cluster (about 1.5 s).

## Full suite (task 4.3)

12 shards on `624178985` through `gate-run.sh` (`full-suite-shards.txt`): 16531 succeeded, 0 failed, 26 cancelled. Per
class test counts equal the census run except for the 15 new testkit tests (`full-suite-count-diff.txt`). Equal counts do
not show that a migration test still tests something; the census and the guard are the evidence for that.

## Where the implementation differs from the design

- `CatalogDump` leaves out one non-time column, `product_events.id`, which a migration fills with a random value.
- Three compared sections are empty in both databases: role-and-database settings, views, comments.
- The staged-migration rule also matches `version.foreach(config.target)`, which four specs use and `.target(` misses.
- The census treats `BEGIN`, `COMMIT`, `ROLLBACK` and `RESET` like `SET`, `SHOW` and `SELECT` (`census-method.md`).
