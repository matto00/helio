## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `994749221c88802e81e6fe13b61d518ee36ad8c6` against the live base `92412ad1e5dd9728a1872057297648c2255b5ebd` (commits c742d7f7b red, a9b93209f
implementation, 994749221 owner answers + pivot-row measurements). Backend only. Owner rulings D6 = leave-reported and D1 = accept are taken as given and
are not findings.

### Phase 1: Spec Review — FAIL

- AC1 (enumeration): PASS. measurements.md section 1.2 re-derives the 11 sites with file:line; I re-read each against the diff and found no value-keyed
  `groupBy`/`toSet`/`distinct`/mutable map left in the nine steps. `OutputSummaryReducer.scala:43` is reported outside scope (D8).
- AC2 (red first): PASS. c742d7f7b (red spec + `red-run.txt`, 15 of 17 failing, 2 guards passing) comes before the implementation commit. Caveat, not
  blocking: in the red commit `ValueKeyedSites.rightOf` used `keys.distinct`, which is itself quadratic on same-hash values and sits inside the timed
  region, so `red-run.txt`'s join inner / join left / lookup failures do not on their own prove the STEP was red. The base re-measure with the fixed harness
  (`measurement-runs/probe-base-3-output.txt`: join inner 128 / 568 ms at 4k / 8k same-hash vs 3.1 / 5.7 ms ordinary; lookup 129 / 569 vs 3.6) shows the
  steps are red, so the claim holds.
- AC3: PASS. Structures chosen, with numbers. The ordinary rows over 10% were escalated, and the owner accepted them (D1).
- AC4 (byte-identical on ordinary data): PASS on the evidence. The differential spec compares `==` plus a class-and-order rendering (`ValueDiffGen.show`)
  over 8 profiles x 600 trials and 12 large-trie trials. The fixture spec compares production JSON (`PipelineRowJson.rowToJsMap`) plus field order over the
  four persona templates, as text and typed. Both are real (not vacuous: a guard test asserts crowded `##`, NaN boxes, more than 4 classes). They fail on a
  first-seen-order mutation (`mutation-runs/m9.txt`: 9 failures, including 3 differential tests and 4 fixture tests).
- AC5: PASS. `ValueKeyedSameHashSpec` is green at HEAD in my fresh run.
- **Issue 1 (spec divergence).** The spec delta says each step "SHALL produce the same output ... as before" and lists "the only exceptions". design D3a
  says "Differences, and nothing else". Yet the implementation knowingly changes a third case: `count_distinct` over the non-transitive
  `Long 2^60` / `Double 2^60` / `BigDecimal(2^60)` triple. Today's immutable `toSet` can count it as 3, and the change gives 1 (design.md Executor Notes;
  pinned by `ValueKeyedNumberPairsSpec:97`; excluded from the generator at `ValueDiffGen.scala` `power`). The class is a same-`##` set of numbers where
  `==` is not transitive. It is not an `R` pair (exact values equal) and not an `H` pair (one `##`), so neither listed exception covers it. The new answer
  is defensible (it matches `groupBy` and `assert unique`), but the normative spec and D3a now claim an exhaustiveness the code does not have.
- Tasks: all checked. 3.3's "ordinary throughput within 10%" is checked although it is not met; this rests on the owner's D1 = accept, recorded in
  design.md and measurements.md. Acceptable, see the suggestion below.
- Scope: no creep. `SameHashNames.withHash` made public is the only change outside the new files. HEL-2215's files are untouched (measurements.md;
  `SourceReadLimits.scala` is read-only here).
- CONSTRAINTS in workflow-state.md: empty, nothing to honour.

### Phase 2: Code Review — FAIL

Gates, my own fresh runs (lane DB `helio_hel2222`, `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`). Raw output is in
`/home/matt/Development/helio/.concertino/scratch/HEL-2222/eval1/`:
- `testOnly com.helio.domain.steps.*`: 47 suites, 831 passed, 0 failed (`steps.txt`).
- `testOnly com.helio.domain.engine.* domain.history.* domain.insights.*`: 106 suites, 2283 passed, 0 failed, 7 canceled (pre-existing assumes)
  (`engine.txt`).
- The 52 top-level `com.helio.infrastructure.persistence.*Spec` suites that no executor shard ran (see Issue 3): 52 suites, 427 passed, 0 failed
  (`persist-top.txt`).
- `npm run check:scala-quality`: clean (soft warnings only, none on new files over budget). `npm run check:openspec`: clean.
- Shard coverage audit: I matched every `*Spec.scala` under `backend/src/test/scala` against the suite headers in the executor's 15 final shard outputs
  (`runs/shard-s*.txt`). Two connector files declare differently named classes and did run. The 52 top-level persistence specs listed above ran in no
  shard. With my run, every spec file is now covered by at least one green run on this HEAD's code. The other shards are the executor's and were not
  re-run by me.
- Skipped hooks: both commits used `git commit -n` and disclosed it in the commit body (CON-313: root eslint fails only on rendered scripts/concertino).
  No undisclosed skip found.

Correctness (D2-D5, D3a): I checked by reading against the scala-library 2.13 semantics.
- Equality direction matches today's: the new key is on the left (`key == candidate.key`), as in `mutable.HashMap.findNode`. The first instance is kept.
  Hash-checked grouping keeps `H` pairs as two groups, as the mutable map did.
- `inGroupByOrder` gives `groupBy` order. Stand-ins carry only the `##`, CHAMP layout is canonical in the hash, and the second stand-in makes a
  multi-key `##` a collision sub-node, as the real keys did. Within a `##`, keys come out in first-seen order, matching the mutable map's chain order. It
  returns a `List` where `Map.map` returned one, and group rows use the input's `iterableFactory`. The engine parity spec caught the -0.0 sum difference,
  and the executor fixed it.
- `PivotStep` `HashMap.from` reproduces `HashMap.map` (column order) correctly, including when there is no pivot value.
- `ValueCanon` honours "== with one ## implies equal canon" for every cell type in design Context, including fractional Float through
  `decimal(f.toDouble)`, which matches Scala `BigDecimal.equals(Float)`; -0.0; whole doubles by exact value; Seq before Product; and a `java.math` kind
  of its own. The `Bucket` miss cache is reset by every `find`, so it is safe.
- dedupe last (`groupOfRow(idx).last == idx`), fillnull (first max in first-seen order) and assert unique (`total - size`) are equivalent to today's.

- **Issue 2 (mechanical, CONTRIBUTING "Imports & Qualifiers": "never inline a fully-qualified name when an import would do").** The repo precedent is a
  renaming import (`import java.lang.{Double => JDouble}` in `JsSemantics.scala:5`, `InsightDigest.scala:4`). Inline `java.lang.*` qualifiers appear at:
  - `backend/src/main/scala/com/helio/domain/steps/ValueCanon.scala:100` `java.lang.Boolean.compare(...)`
  - `backend/src/test/scala/com/helio/domain/steps/ValueDiffGen.scala:79` `case d: java.lang.Double`
  - `backend/src/test/scala/com/helio/domain/steps/ValueGroupsSpec.scala:36` `a[java.lang.Long]`, `:40` `a[java.lang.Double]`
  - `backend/src/test/scala/com/helio/domain/steps/ValueKeyedDifferentialSpec.scala:165` `case d: java.lang.Double`

  `check:scala-quality` does not list `java.lang`, so it misses these, but the rule binds.
- **Issue 3 (evidence accuracy).** `shards.md` row s9c says "`infrastructure.persistence.{auth,pipelines,sources}.*` and its top-level specs | 62 suites".
  62 is exactly 14 + 34 + 14 (the three subpackages), and `runs/shard-s9c.txt` shows no top-level persistence suite. The 52 top-level persistence specs
  (RLS, Flyway migration and grants specs among them) were never run. The closing sentence's "not proven to cover every spec file" understates a concrete
  gap. My run above closes the gap (green), but the artifact still states coverage that did not happen.
- File lengths: every file created or grown is under 400 lines (largest `ValueGroups.scala` 232; `PivotStep.scala` 176 -> 181; `AggregateStep.scala`
  189 -> 190).
- DRY / modular / dead code / over-engineering: fine. One helper replaces nine ad hoc structures. No TODOs, no unused imports seen.
- Type safety: `group.key.asInstanceOf[Seq[Any]]` in Aggregate/GroupBy/Pivot is safe (the key function returns a `Seq`). Non-blocking, see below.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change.

### Overall: FAIL

### Change Requests

1. Spec and design exhaustiveness (Issue 1). Add the third accepted difference to
   `openspec/changes/keep-value-keyed-steps-linear/specs/pipeline-value-keyed-steps/spec.md`, as a third bullet under "The only exceptions". The bullet
   covers three or more numbers of different types with one hash code where `==` is not transitive (e.g. `Long` 2^60, `Double` 2^60, `BigDecimal(2^60)`):
   `count_distinct` MAY count them differently from before (now as `groupBy` and `assert unique` count them). Add the same as a third numbered item under
   design.md D3a "Differences, and nothing else" (move it up from Executor Notes). Add one line to the `ValueGroups.scala` class comment's exception
   list (lines 380-385), which currently names only the two pair kinds.
2. Inline FQNs (Issue 2). Replace each inline `java.lang.*` with a top-of-file renaming import, following repo precedent:
   - `ValueCanon.scala:100`: `import java.lang.{Boolean => JBoolean}` and `JBoolean.compare(...)`.
   - `ValueDiffGen.scala:79`: `import java.lang.{Double => JDouble}`.
   - `ValueGroupsSpec.scala:36,40`: `import java.lang.{Double => JDouble, Long => JLong}`.
   - `ValueKeyedDifferentialSpec.scala:165`: `import java.lang.{Double => JDouble}`.
3. Coverage record (Issue 3). Correct `shards.md` row s9c to what ran (the three subpackages, 62 suites). Add the 52 top-level
   `infrastructure.persistence.*Spec` suites as their own shard row: either re-run them (`testOnly` with the 52 class names; they fit in one run, about
   3-4 min here) and cite that runner output, or cite this evaluation's run
   (`.concertino/scratch/HEL-2222/eval1/persist-top.txt`: 52 suites, 427 passed). Replace the closing caveat with a statement of how coverage was checked.
   After the fixes in 1 and 2, re-run `testOnly com.helio.domain.steps.*` (the files touched).

### Non-blocking Suggestions

- origin/main has moved past the base: `8f571f2f1` HEL-2210 (backend CI timing and build.sbt test grouping). Per the brief, merge from main before the
  final gate. Task 3.5's "nothing to merge" is now stale.
- tasks.md 3.3: add "(not met on the few-group rows; owner D1 = accept)" next to the checked 10% verify, so the checkbox does not read as met.
- measurements.md 1.1 could note that the committed `red-run.txt` join/lookup reds came from the quadratic-`distinct` harness, and point to
  `probe-base-3` as the step-only red. The note is currently only in section 3.3.
- The base re-measure `probe-base-3` is one run of 3 repeats per row, against the "3 runs" the brief asked for. The after side is 3 runs.
  Owner-irrelevant given the 100x-plus gap, but say so.
- `ValueCanon.of` has no case for `Char` (`'a' == 97` with one `##` would be split by the canon). No step produces a `Char` cell, so this is harmless.
  A one-line comment would stop a future caller from relying on it.
- `ValueGroups[T]` returns `key: Any`, which forces the three `asInstanceOf[Seq[Any]]` casts. A key type parameter would remove them. Optional.
