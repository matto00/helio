## Skeptic Report — final gate (round 2, skeptic-final-2.md)

I reviewed HEAD `5cf7d841d4fe658ffdb7c02132a90dfa62a8c8f4` against the live base `12e626cd42d63c5c5608cf459fed31ee229edb18`. I got the base from
`resolve-review-base.sh` (exit 0).

Evidence directory: `E=/home/matt/Development/helio/.concertino/runs/HEL-2222/evidence/.concertino/scratch/HEL-2222/skeptic-final-2/`.

Every run used detached scratch worktrees at the base and at HEAD, both since removed. No server was started, because this change has no UI.

### What I verified (with evidence)

**The merge adds no backend change.**
- `git diff d5460381e 5cf7d841d --name-only` lists only `frontend/`, `openspec/` and one `e2e/` spec, all from HEL-2213.
- The backend is identical between round 1's base `8f571f2f1` and today's base `12e626cd4` (empty `git diff -- backend`). So round 1's base dump is still a valid baseline.

**CR1 (pivot's empty row class) is fixed.**
- At `PivotStep.scala:124-125`, `valueColumnsMap` is `Map.empty` when there are no pivot groups, and `HashMap.from(...)` otherwise.
- I re-ran round 1's `SkepticDumpSpec` at HEAD. It covers the 4 persona templates (text and typed), and 900 generated trials. It records SHA-256 digests of the compact JSON plus the class of every map and seq.
- Diffed against round 1's base dump, all 110,996 of 110,996 cases are identical (`$E/dump-diff-vs-round1-base.txt`, 0 lines). Round 1 had 111 differences, all from this one cause.
- I then ran a fresh-seed variant (`$E/specs/SkepticDump2Spec.scala`: 1,200 trials, different seeds) on both trees. All 146,996 of 146,996 cases are identical (`$E/dump2-diff.txt`, 0 lines).
- The end-to-end chain (a pivot with no index over an all-null column, then 4 window columns) now gives the base's output on both trees:
  - row class `EmptyMap$`
  - output `{"zeta":1,"alpha":1,"mid":1,"beta":1}`
  - (`$E/head-Chain.txt`, `$E/base-Chain.txt`)
- The new pin test (`ValueKeyedDifferentialSpec` "give an empty Map, not a HashMap ...") chains a column-adding step.
- `ValueDiffGen.show` now prints map classes. `red-map-shape-run.txt` shows 1 failure before the fix, and mutation `m13.txt` shows 2 failures when the `HashMap` is restored.

**CR2 (count_distinct over a pair with different hash codes) is resolved by documenting it.**
- The behaviour is unchanged on purpose: at HEAD, `BigDecimal("4E19")` with `4.0E19` counts 2, and with 3 more values counts 5 (`$E/head-Count.txt`).
- That difference is now an exception in three places, all worded the same way:
  - spec.md (bullet 3 of the exceptions)
  - design.md D3a
  - `ValueGroups.scala:24-25`
- It is pinned in `ValueKeyedNumberPairsSpec` ("count as two values in count_distinct ...").
- One correction to my own round-1 probe. Its "Long 2^53+1 / Double 2^53" line typed both literals as `Seq[Any]` without an ascription, so Scala widened the Long to a Double. That line measured two equal Doubles, not an H pair.
- The pin test types the values as `Any` (`hLong: Any`, `hDouble: Any`), which is the correct form.

**Whole-change review against the acceptance criteria.**
- **AC1 (enumeration).** I grepped `domain/steps/*.scala` myself for every hashed construct: `groupBy`, `toSet`, `distinct`, `mutable.*`, `HashMap`, `HashSet`, `toMap`, `diff` and `intersect`.
  - Every site keyed by a cell value now goes through `ValueGroups`: aggregate (both the grouping and count_distinct), groupby, pivot (the index and the column), window, dedupe first and last, join (including `checkOutputSize`), lookup, fillnull mode, and assert unique.
  - The remaining hits are keyed by column names, config strings or Int indices: `WindowRolling:42` is row indices, `JoinColumnNaming`, `SelectStep`, and the `ConvertFormatStep` header set.
  - Pivot's generated names (`<values>_<v>`) are the D6 item, which the owner ruled leave-reported. measurements.md 1.3 records the numbers.
- **AC2 (red first, same harness).**
  - Fresh run: `ValueKeyedSameHashSpec` plus `ValueKeyedSites`/`SameHashNames` from HEAD, run on a base worktree. 15 of 15 step tests fail and both guards pass (`$E/base-samehash-run.txt`).
  - At HEAD, the same spec passes inside the full steps run below.
  - measurements.md gives the median and spread of at least 3 runs per row, and the raw files are in `measurement-runs/`.
- **AC3 (choice rests on numbers).** The lane chose structures that do not degrade, not a refusal.
  - The ordinary-throughput tables before and after are present.
  - D1 (accept the few ordinary rows over 10%) is the owner's ruling, recorded in measurements.md.
  - No value refusal was introduced.
- **AC4 (byte-identical on ordinary data).**
  - The existing step tests plus the differential and fixture specs: `testOnly com.helio.domain.steps.*` at HEAD gives 47 suites, 833 passed, 0 failed (`$E/head-steps-run.txt`).
  - The two independent dumps above compare against the real base code, with no oracle copy.
- **AC5 (regression test that fails on today's code).** It is red on base and green at HEAD, as shown under AC2.

**Code review of `ValueGroups` and `ValueCanon`.**
- **`inGroupByOrder` reproduces `groupBy`'s order.** It uses at most two identity stand-ins per `##`, so a hash code shared by two or more keys forms a collision node, as the real keys do. That relies on `groupBy` folding a `mutable.HashMap` into `immutable.HashMap`, whose order depends only on hashes except within one full hash code, where first-seen order holds.
- **Group rows keep the input's `Seq` class**, through `items.iterableFactory`.
- **I found no quadratic path for the cell types the steps produce.** The `missed*` cache in `Bucket` is overwritten on every miss and consumed only by the `add` that follows its own `find`.
- **The canon contract (`==` with the same `##` implies a canon tie) holds** for:
  - Int/Long/Short/Byte, whole and fractional Double/Float, and Scala `BigDecimal`. `BigDecimal.equals(Double)` requires `equals(decimal(d))`, which is the canon used.
  - NaN, compared by box identity.
  - java.math numbers.
  - Seq, Set, Map and Product.

  The documented D3a rounding pairs are the only places where `==` and the canon disagree.

**Housekeeping.**
- Every changed backend file is under 400 lines; the largest is `WindowStep.scala` at 364, unchanged in length.
- The change shares no file with the HEL-2215 worktree (`comm -12` of the two name lists is empty).
- No migrations.
- My scratch worktrees are removed, and no java process has its cwd in them.

### Verdict: CONFIRM

### Non-blocking notes
- Round 1's note still stands. `ValueDiffGen`'s claim that it builds no H pair is not checked by a guard. A one-line guard per trial would make the exclusion executable.
- `evaluation-3.md` is untracked in the worktree. The orchestrator should commit it with the delivery artifacts if it is meant to ship.
- The D6 follow-up question with the owner blocks only Delivery, as briefed. Nothing in this review depends on it.
