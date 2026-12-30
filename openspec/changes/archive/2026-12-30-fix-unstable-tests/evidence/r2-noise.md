# D9: plain ratio against excess over the ordinary twin

## How one run is measured

A temporary test in `WideRowRunSameHashSpec` (removed afterwards), on the two pipelines of the probe: one hashed map of the names
(`base`), the smallest of 3 reads of the ordinary-names Output (`twin`), the smallest of 3 reads of the same-hash Output
(`request`), all process CPU. `plain` = request / base (what R2 asserted), `excess` = (request - twin) / base (what it asserts
now). These are the figures of the probe's fast path, which it asserts first. 20 runs alone, then 20 with the planted heap, in one
test JVM (`-Xmx` 2g).

"The planted heap" is the plant of `red-d9.txt`: a live heap held by the test and one `System.gc()` inside each timed read. A live
heap alone did not do it (the read is about 70 ms and rarely meets a collection), and background allocation over the heap moved
the hashed map's own cost as much as the read's. So this is a planted collection cost, one possible source of what a long full
run showed, not the one seen there.

## Figures

| heap held | condition | n  | plain mean | plain sd | plain max | excess mean | excess sd | excess max |
| --------- | --------- | -- | ---------- | -------- | --------- | ----------- | --------- | ---------- |
| 200 MB    | alone     | 20 | 0.091      | 0.008    | 0.105     | 0.046       | 0.015     | 0.070      |
| 200 MB    | heap      | 20 | 0.658      | 0.028    | 0.714     | 0.037       | 0.054     | 0.089      |
| 200 MB    | all       | 40 | 0.375      | 0.288    | 0.714     | 0.042       | 0.040     | 0.089      |
| 150 MB    | alone     | 20 | 0.087      | 0.010    | 0.102     | 0.046       | 0.010     | 0.053      |
| 150 MB    | heap      | 20 | 0.552      | 0.014    | 0.583     | 0.058       | 0.015     | 0.100      |
| 150 MB    | all       | 40 | 0.319      | 0.236    | 0.583     | 0.052       | 0.014     | 0.100      |

Raw lines: `r2-pairs-heap200.txt`, `r2-pairs-heap150.txt`. The first series used the red run's 200 MB and read higher (0.66) than
the 0.48 to 0.52 of the real failure; the second series was added at 150 MB to come near it (0.55). Both are reported.

The red run itself (`red-d9.txt`, 200 MB) read 0.53 for the same-hash names and 0.49 for the ordinary control under the same plant.

## Pass condition (design D9)

Over all 40 runs the excess's standard deviation is not larger than the plain ratio's (0.040 against 0.288; 0.014 against 0.236),
and its largest value is at most 0.35 (0.089; 0.100). Met in both series.

Inside one condition the excess is NOISIER than the plain ratio in three of the four cases (standard deviation 0.015 against 0.008,
0.054 against 0.028, 0.015 against 0.014; equal at 0.010 in the fourth): it is a difference of two readings. The margin to the
0.5 limit is what protects the test.

## The fault it still catches

`mutation-d9.txt`: a hashed map built over the column names in the read path reads an excess of 1.75 (limit 0.5).
