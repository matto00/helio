## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `83da4bcfd92acb6773182fe4179c50c50532eb48` against the live base `8f571f2f19cf5dfc1eec15ca76f9208d272f84fc` (origin/main, which now includes
HEL-2210). New since evaluation-1: acc53dbba (the fixes for cycle 1's change requests) and 83da4bcfd (merge of origin/main). Owner rulings D6 = leave-reported
and D1 = accept are given and are not findings.

### Phase 1: Spec Review — PASS

- CR1 is resolved. `spec.md` now introduces the exceptions as "two of them, or three where `==` is not transitive" and adds a third bullet for
  `count_distinct` over the Long/Double/BigDecimal 2^60 triple. design.md D3a has a matching item 3, and the `ValueGroups.scala` class comment (lines 24-25)
  names it too. Spec, design, helper comment and the pin (`ValueKeyedNumberPairsSpec`) now agree.
- tasks.md 3.3 now states that the 10% ceiling is met only through the owner's D1 = accept. measurements.md 1.1 now says that the first table and the
  join/lookup reds in `red-run.txt` came from the quadratic-`distinct` harness, and that the step-only base is the single `probe-base-3` run.
- Merge 83da4bcfd: compared with the new base, the branch's backend diff is the same 20 `backend/src` files as before. The merge brought only HEL-2210's CI
  and build tooling, with no conflict edits to this change's files. Task 3.5's merge-from-main is now done.
- workflow-state.md CONSTRAINTS: empty.

### Phase 2: Code Review — PASS

Fresh gates on this HEAD (lane DB `helio_hel2222`, `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`). Raw output is in
`/home/matt/Development/helio/.concertino/scratch/HEL-2222/eval2/`:
- `testOnly com.helio.domain.steps.* com.helio.domain.engine.*`: 145 suites, 2956 passed, 0 failed, 7 canceled (existing assumes). This covers the five
  files edited in acc53dbba and the engine parity spec (`steps-engine.txt`).
- `npm run check:scala-quality`: clean. `npm run check:openspec`: clean.
- Not re-run: the other shards (executor's s1-s9c plus the evaluator's s9d in cycle 1). acc53dbba changed only an import, one call, comments and test
  imports, and the merge changed none of this change's files, so those green runs still apply to this code. The final gate and CI will run on the
  merged tree.

Change request checks:
- CR2 is resolved. Every inline `java.lang.*` is now a renaming import: `ValueCanon.scala` (`JBoolean`), `ValueDiffGen.scala` (`JDouble`),
  `ValueGroupsSpec.scala` (`JDouble`, `JLong`) and `ValueKeyedDifferentialSpec.scala` (`JDouble`). I grepped the whole branch diff again for inline
  qualified names. The only hit is a test-name string (`"keep a java.math.BigDecimal apart ..."`), which is not code.
- CR3 is resolved. In `shards.md`, s9c is corrected to the three subpackages, s9d records the 52 top-level persistence suites with their source, and the
  closing paragraph states how coverage was checked.
- Skipped hook: acc53dbba used `git commit -n`, and the commit body says so (CON-313: eslint fails only on the rendered scripts/concertino files). The other
  hook steps were run by hand, and my own runs above confirm them.
- File lengths: the largest touched file is `WindowStep.scala` (364 lines, unchanged by this change). The new files are `ValueGroups.scala` (234) and
  `ValueCanon.scala` (114), both under 400.
- The new `ValueCanon.of` comment about `Char` covers cycle 1's non-blocking note.

Correctness findings from cycle 1 (D2-D5, D3a, order reproduction, the equality direction, the pivot `HashMap.from` column order, the differential and
fixture specs, mutations) stand. acc53dbba changes no behaviour.

### Phase 3: UI Review — N/A

Backend only. No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change.

### Overall: PASS

### Non-blocking Suggestions

- The D6 follow-up question (the quadratic cost, after the step, of reading and writing a wide pivot row: `RowColumnOrder.orderRow` is 1.85 s at 16,000
  names) is still with the owner. Per the orchestrator, it blocks Delivery, not this gate.
- `ValueGroups[T]` still returns `key: Any`, so Aggregate, GroupBy and Pivot need `asInstanceOf[Seq[Any]]`. Optional.
