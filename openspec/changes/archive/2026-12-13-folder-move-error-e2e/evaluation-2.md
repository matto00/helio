## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed commit: c9f2d47a6f25089ee3cf4ed4bb312e8199c280b9 (base c378a43d52f480fa5286d4b813c82df13043cf42, resolved live).
Cycle-2 delta (352e2d49b..c9f2d47a6): `e2e/hel2108-folder-move-error.spec.ts` (+3/-10) and `evidence/green.txt`.

### Phase 1: Spec Review — PASS
- Cycle 1's ticket and design coverage is unchanged. The ticket's acceptance criteria (ACs) are all still met at both widths for all three kinds.
- The executor removed the unexercised "neighbour not followed by an error row" assertion, as cycle 1 suggested
  (non-blocking). The right-item proof is still in place, at spec:198-204: the moved item's own `following-sibling::tr[1]` is
  the extra row and holds the message, its preceding row is the moved item, and `main` has exactly one extra row and
  one message. `names.neighbour` is still seeded, so a wrong-item attachment remains observable.
- Scope: test-only. Product code has no diff after my mutations; the only untracked file is `evaluation-1.md`.

### Phase 2: Code Review — PASS
Cycle-1 change requests:
1. Inline `import("@playwright/test").Route`: fixed. `type Route` is now in the top-level import (line 1), used at
   line 173, and the file has 0 `import(` occurrences.
2. `timeout: 60_000`: dropped (line 14 is now `{ mode: "parallel" }`), as design.md D7 requires.

Gates, run fresh by me in WORKTREE_PATH:
- `npm run lint` exit 0; `npm run typecheck` exit 0; `npm run format:check` exit 0.
- `tsc -p e2e/tsconfig.json --noEmit` exit 0; `eslint --max-warnings=0` on the spec exit 0. The file has 258 lines.
- Full spec on the lane servers, with lane `DATABASE_URL` and `DB_USER` in the same command as `start-servers.sh` and
  Playwright, 2 workers: **6 passed (29.3s)** under the default 30 s per-test timeout (slowest 11.1 s). The 6
  throwaway users were deleted.
- M1, re-run on the current spec (`hidden` on the error `<tr>`, FolderedTableBodies.tsx:84): **6 failed**, each at
  `expectReadable` (spec:133 via spec:219) `toBeVisible` with "Received: hidden". Reverted.
- M2, re-run on the current spec (`actionError !== null && rows[rows.indexOf(item) - 1]?.id === actionError.itemId`,
  line 83): **6 failed**. Sources at 1280 and 390 fail at (a) `toHaveClass(/folder-table__extra-row/)` with element not
  found. Pipelines and connectors at both widths fail at `toHaveCount(1)` with received 0. The result matches cycle 1, so
  removing the neighbour assertion did not weaken M2 detection. Reverted.
- `green.txt` now holds raw Playwright output plus a short note. It is consistent with my run.

No new issues.

### Phase 3: UI Review — N/A
No trigger path changed (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`). The UI behaviour was
exercised end-to-end by the spec runs above. Cycle 1's 390 px screenshot (persisted at
/home/matt/Development/helio/.concertino/runs/HEL-2108/evidence/e2e-evidence/HEL-2108/move-error-connectors-390.png)
still applies, because this cycle's delta does not touch the asserted UI path.

### Overall: PASS

### Non-blocking Suggestions
- `red-m1-hidden.txt` and `red-m2-wrong-item.txt` are still hand-condensed and were recorded against the cycle-1
  spec. This report records independent re-runs of both mutations against the current spec (c9f2d47a6), so the
  red claim rests on fresh evidence.
