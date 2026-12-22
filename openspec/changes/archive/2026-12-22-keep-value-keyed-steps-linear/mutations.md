# HEL-2222 mutations (task 3.4)

Each mutation was applied by hand to the implementation, `testOnly com.helio.domain.steps.Value*` (all five new spec files, full) run, the runner output
saved as `mutation-runs/m<N>.txt`, and the mutation reverted. `mutation-runs/mclean.txt` is the same run with every mutation reverted (61 passed).

| # | Mutation | Caught by (named tests in the run output) | Run |
| -- | -- | -- | -- |
| 1 | A Scala `distinct` restored in `AssertStep.evalUnique` (one site; the restored `groupBy`/`toSet`/mutable-map of the other sites degrade the same way) | `ValueKeyedSameHashSpec`: "run assert unique over values that share one hash code in about the time of ordinary values" | m1 |
| 2 | Threshold off by one (`Crowded` 8 -> 9) | `ValueKeyedNumberPairsSpec`: "split exactly when 9 keys already hold the ## as the second member arrives (the threshold, off-by-one guard)". NOT caught at first by the existing 8-or-fewer / 9-or-more tests (they straddle the threshold by 2); the boundary test was added because of this run | m2 |
| 3 | Ordered index dropped (`find` always scans) | `ValueKeyedSameHashSpec`: 12 of 15 same-hash tests (aggregate group by, count_distinct, groupby, pivot index, window, dedupe, join, lookup, fillnull ...) | m3 |
| 4 | `Canon` of a Long differs from the Canon of the Double of the same value (`1L` vs `1.0`) | the differential spec for every step, `ValueGroupsSpec` "hold the keys that are == ...", "be keyed by the first instance seen ...", "keep a java.math.BigDecimal apart ..." | m4 |
| 5a | `Canon` merging distinct NaN boxes (`CNaN(0)`) | NOT caught, and correctly: `Canon` may be coarser than `==` (the contract is "== with one ## implies equal canon"); a coarser canon only puts more keys in one candidate list, which `==` then splits. An equivalent mutant (only slower on NaN-heavy crowded buckets). | m5a-nan-merged-equivalent |
| 5b | `Canon` of a NaN not stable for one box (finer than `==`) | `ValueGroupsSpec` "keep a NaN box apart from every other NaN box, and find a box again", plus 7 differential tests | m5 |
| 6 | A fractional Double canonicalised by its exact binary value instead of `BigDecimal.decimal` | `ValueGroupsSpec` "hold BigDecimal(\"0.1\") with 0.1d, and keep 1.1f apart from 1.1d" | m6 |
| 7 | A whole Double canonicalised by `BigDecimal.valueOf` instead of its exact value | `ValueGroupsSpec` "hold whole doubles beyond 2^53 with the Long of the same value (one ##)" and 8 differential tests | m7 |
| 8 | Second stand-in dropped from `inGroupByOrder` | the three differential order tests ("give today's rows in today's order for any values", "... columns and order") | m8 |
| 9 | Order reproduction replaced by first-seen order | `ValueGroupsSpec` "give the groups in the order groupBy iterates them", "give today's order when thousands of different values spread over the hash trie", 3 differential tests, 4 fixture tests ("give the same JSON from every changed step ...") | m9 |
| 10 | The LAST key instance kept instead of the first | `ValueGroupsSpec` "be keyed by the first instance seen (a Long, then a Double ...)" and "... when the Double comes first", differential tests, the 2^60 count_distinct pin | m10 |
| 11 | fillnull keeps the last of the most frequent values | the fixture spec (4 tests) and the differential "fill with today's mode (the first of equally frequent values)" | m11 |
| 12 | dedupe keep-last off by one | the differential "keep today's rows for any values, first or last", "give today's order when thousands of ...", 4 fixture tests | m12 |
| 13 | (final skeptic, round 1) `PivotStep` builds its value-columns map with `HashMap.from` even when there is no pivot value (the HashMap row restored) | `ValueKeyedDifferentialSpec` "pivot ... give an empty Map, not a HashMap ..." and "give today's rows, columns and order for any values" (the class now part of `ValueDiffGen.show`) | m13 |

Mutation 13 was found by the final skeptic, not by me: before it, `ValueDiffGen.show` did not print a map's class. `red-map-shape-run.txt` is the differential and fixture
specs with `show` printing the class, on the code BEFORE the fix (1 failure: `"[HashMap]{}" was not equal to "[EmptyMap$]{}"`, profile 0 trial 168); `green-map-shape-run.txt`
is the same code after the fix (64 passed). Every other changed step showed the same map class as today in all 600 x 8 trials.

Mutation 1 stands for "a Scala `groupBy`/`distinct` restored per site": every other site's red test in `ValueKeyedSameHashSpec` fails the same way on the base commit
(`red-run.txt`: 15 of 17 failed before the change), which is the per-site evidence.
