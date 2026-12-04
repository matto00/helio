## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `457c50311659a35fcd2d7a84bd8fd36ef94b9a05` against the live-resolved base `badce8831758f2b9211bdd6365061102d317ba0b`.
The cycle-2 delta is commit 457c50311. Raw gate output is in the main checkout's `.concertino/scratch/HEL-1951/eval2-*.txt`.

### Phase 1: Spec Review — PASS

**CR2 (spec and D4 overstated "400 everywhere") is resolved.**
- spec.md, scenario "Every write path validates the same way", now states the real behaviour. Every path answers 400 and
  writes nothing, except a patch-set output update edit. That edit keeps the existing patch-set contract: 200 with
  `edits: []` and a `failure` naming the path.
- design.md D4 says the same thing. Both match what I observed live in cycle 1.
- evaluation-1.md was committed unchanged (byte-identical to the file I wrote).

Every cycle-1 Phase 1 finding still holds:
- All ACs are met.
- Only the three documented restore paths are exempt.
- The allowed key set matches what the frontend reads.
- The edits to existing tests are genuine contract changes.
- The tasks.md [C1] constraint is honoured.

### Phase 2: Code Review — PASS

**CR1 (OutputRoutesSpec growth) is resolved.**
- The two added comment lines are gone.
- `git diff --numstat base...HEAD` on the file shows 3 added and 3 removed.
- The file is 2159 lines, equal to base, so the PR no longer grows an over-limit file (CONTRIBUTING.md:24).

**CR2 test half is resolved.**
- `OutputChartOptionsWriteSurfacesSpec` replaces the `info(...)` lines with assertions:
  - The patch-set create case asserts `code.intValue shouldBe 400`.
  - The patch-set update case asserts 200, `edits` equal to `[]`, and a `failure` field that includes `chartOptions.bar.stacked`.
- These assertions can go red. If validation were skipped on the update path, the edit would apply and `edits` would be
  non-empty. They complement the existing checks that the body contains no sentinel value and that the stored config is unchanged.

**Both cycle-1 non-blocking suggestions were also taken.**
- `V117DeadOutputConfigKeysMigrationSpec` now counts the stray-chartOptions configs and asserts `strayCount > 0`, so the branch cannot silently go dead.
- `ChartOptionsRules` replaces `Entries.find(...).get` with a precomputed `ByEntryOrder` map. The message keeps the same
  display order, and the rules spec stays green.

**Gates (run fresh by me):**
- `sbt -J-Xmx3g testOnly` (nice 19) passed 165 tests with 0 failures. Suites: ChartOptionsRulesSpec,
  OutputChartOptionsWriteSurfacesSpec, OutputChartOptionsStoredRowsSpec, V117DeadOutputConfigKeysMigrationSpec,
  OutputConfigValidationSpec, OutputHeatmapHistogramSpec, OutputRoutesSpec.
- `npm run check:scala-quality`, `npm run lint` and `npm run format:check` all exit 0.
- Not re-run this cycle: frontend jest, the frontend build and helio-mcp tests. Cycle 2 changes no frontend or helio-mcp
  file. All three were green at cycle 1 on the same frontend and helio-mcp content.

### Phase 3: UI Review — PASS (carried from cycle 1; no UI-affecting change in cycle 2)

- Cycle 2 touches no `frontend/**`, `schemas/**`, `openspec/specs/**` or `ApiRoutes.scala` file.
- The one main-code change is a refactor of a message lookup that keeps the same output.
- Cycle 1's live check therefore still stands:
  - A lane-DB row holding unknown chartOptions keys rendered byte-identically to the baseline (canvas SHA-256 `96996d00…`; screenshot sha256 `b7a978b9…`).
  - The rows route returned 200.
  - There were no console errors.
  - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1951/evidence/.concertino/scratch/HEL-1951/eval1-panel-{before,after}.png`.
- No servers were started this cycle.

### Overall: PASS

### Non-blocking Suggestions
- Lane DB residue from cycle 1 remains: my throwaway user `a4f1163d-a12b-4d4b-8b5f-83310ec75061` and the executor's probe user, both on `@helio.test`.
  `buildUserDeleteSql` refuses that domain, so neither was deleted. Drop them with the lane DB.
