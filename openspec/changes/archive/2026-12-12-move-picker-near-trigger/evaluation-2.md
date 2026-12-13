## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `5ca153070ae284c41906c23340bddcd9a4a592f1`. The base `66f1049f2` was resolved live. The cycle-2 delta
against `ecaba4fd8` touches four files: `FolderedTableBodies.css.test.ts`, `design.md`, `green-run.txt`, and
`evaluation-1.md` (committed verbatim). No application code, CSS or e2e spec changed, so cycle 1's full e2e run (167
tests green at `ecaba4fd8`) and its running-app check still apply.

### Phase 1: Spec Review — PASS

- Cycle 1 CR 1 (D6 red proof) is addressed. `green-run.txt` now records the mutation: a second identical
  `GET /api/pipelines` from `getPipelines`. With it, `expect(listRequests).toHaveLength(1)` fails at both 390 and
  1280 px ("Expected length 1, Received length 2"), and the mutation is reverted. I confirmed the revert:
  `git diff ecaba4fd8..HEAD -- frontend/src` holds only the test file, so `pipelineService.ts` is unchanged. Task 3.1's
  D6 claim now matches the evidence.
- The cycle-1 note about focus after a mid-open viewport switch is recorded in design.md as a known edge.
- Every other Phase 1 finding from evaluation-1.md is unchanged: all acceptance criteria and owner items are met, C15
  is met, desktop placement is unchanged, and the test updates are legitimate.

### Phase 2: Code Review — PASS

I re-ran the gates fresh at HEAD on the lane DB:
- lint: exit 0
- format:check: exit 0
- typecheck: exit 0
- `npm test`: 1373 + 12100 tests, all pass

I did not re-run the build or e2e, because no application or spec code changed since the cycle-1 run.

`FolderedTableBodies.css.test.ts:79-80`: the regexes `/(^|[\s;{])width:\s*44px\s*;/` and the matching height regex no
longer match `min-width: 44px` or `min-height: 44px`, because the character before `width` there is `-`. The test now
tells the `::after` expander apart from the painted box it replaced, and it still passes against the real CSS.

### Phase 3: UI Review — PASS

There is no UI-affecting change in this cycle. Cycle 1's checks stand:
- the 390 px sheet in light and dark on all three tables;
- desktop at 1280 px matching the baseline in both themes;
- the running-app check of the mode switch and the Escape focus return.

### Overall: PASS

### Non-blocking Suggestions

- Visual judgment for the skeptic, carried from cycle 1: in the sheet, Cancel has the same bordered row treatment as
  the destination options, with muted text only.
