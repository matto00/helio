## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 352e2d49bbd22eafa0764c1010674a03b4c48c0b (base c378a43d52f480fa5286d4b813c82df13043cf42, resolved live).
Diff: `e2e/hel2108-folder-move-error.spec.ts` (new, 265 lines) plus the change dir (artifacts and evidence). No product code changed.

### Phase 1: Spec Review — PASS
- AC1 (fail the move, error row on the right item, readable, 1280 and 390 px): covered for sources, pipelines and
  connectors at both widths. The 500 comes from `page.route` on that one item's `PUT .../folder`; the hit counter proves the
  request left the page exactly once.
- AC2 (item stays put, retry/dismiss as designed): rollback is checked (still in "Folder Raw", not in "Folder Finance").
  Dismiss is re-open, then Cancel, then no row. Retry is unroute, re-pick, then filed in Finance, which survives a reload.
  The design's "Design-gate refinements" are all adopted: `scrollWidth <= clientWidth`, `scrollIntoViewIfNeeded`,
  scrolling the table's own scroller to its right end, the dismiss path, and the header check kept as a sanity check only.
- AC3 (a mutation that hides the row turns it red): independently confirmed (see Phase 2).
- Executor point (1), order-independent "right item" check: accepted. The spec asserts that the moved item's own
  `following-sibling::tr[1]` is a `.folder-table__extra-row` containing the message, that this row's preceding row is the
  moved item, and that `main` holds exactly one extra row and one message. Together these prove the row is on the
  right item whatever the sort order, so it is equivalent to or stronger than the design's fixed-neighbour check. One
  observation: under M2 the row never actually lands under the Raw neighbour. Table order is not creation order, so
  in 4 of 6 tests M2 shows as "message count 0" and in 2 as "no row after the moved item". The neighbour assertion
  is therefore an unexercised, redundant guard. It does no harm.
- Scope: test-only, as designed. Product code has no diff (`git status` is clean after my mutations).

### Phase 2: Code Review — FAIL
Gates, run fresh by me in WORKTREE_PATH:
- `npm run lint` passed (exit 0); `eslint --max-warnings=0 e2e/hel2108-folder-move-error.spec.ts` passed (exit 0).
- `npm run typecheck` passed (exit 0). It covers `frontend/` only, so I also ran `tsc -p e2e/tsconfig.json --noEmit`,
  which passed (exit 0).
- `npm run format:check` passed (all files use Prettier style).
- Jest and the frontend build were not triggered: no `frontend/**` change.
- Full spec against the lane servers (start-servers.sh with lane `DATABASE_URL` in the same command; Playwright run
  with `DATABASE_URL`, `DEV_PORT=7540`, `--workers=2`): **6 passed (28.5s)**, and the 6 throwaway users were deleted.
- M1, re-run by me (`hidden` on the error `<tr>`, FolderedTableBodies.tsx:84): **6 failed**, each at
  `expectReadable` spec:133 `toBeVisible` with "Received: hidden". Reverted with `git checkout`.
- M2, re-run by me (`actionError !== null && rows[rows.indexOf(item) - 1]?.id === actionError.itemId`, line 83):
  **6 failed**. Sources failed at (a) `toHaveClass(/folder-table__extra-row/)` with element not found. Pipelines and
  connectors failed at `toHaveCount(1)` with received 0. This matches the executor's summary. Reverted.
- Executor point (2), truncated M1/M2 transcripts: the files are curated summaries and say so. My own runs corroborate
  both, so this is not blocking.
- Executor point (3): resolved by my own lint and typecheck runs above.

Issues:
1. **CONTRIBUTING.md:70 (Imports & Qualifiers, "Always import at the top of the file; never inline a fully-qualified
   name when an `import` would do")** is violated at `e2e/hel2108-folder-move-error.spec.ts:173`:
   `const fail = (route: import("@playwright/test").Route) => {`. The file already imports from `@playwright/test`
   on line 1. This is new code, and the PR policy is to fix findings in the PR that causes them.
2. **design.md D7 deviation** at `e2e/hel2108-folder-move-error.spec.ts:14`:
   `test.describe.configure({ mode: "parallel", timeout: 60_000 })`. D7 says to keep the 30 s default and "raise to
   60 s only if a test measurably needs it (state which)". No test is named and no measurement is given. Measured
   durations are 6-11 s green and at most 16 s red, so nothing needs 60 s.

Everything else is clean: no dead code, no magic values beyond the named constants, per-test isolated users (keeps
the 120 req/min budget), no fixed waits, the file is under 400 lines, and the connector seeding is copied, not
imported from the HEL-2114 lane's spec.

### Phase 3: UI Review — N/A
No trigger path changed (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`). The UI behaviour was
still exercised end-to-end by the spec runs above. I looked at the 390 px connectors evidence screenshot from my green
run: the error text sits directly under the moved Raw item, fully inside the scroller after it is scrolled to its right
end, and is not covered by the "Raw"/"Finance" headers. Persisted at:
ref=/home/matt/Development/helio/.concertino/runs/HEL-2108/evidence/e2e-evidence/HEL-2108/move-error-connectors-390.png

### Overall: FAIL

### Change Requests
1. `e2e/hel2108-folder-move-error.spec.ts:1` and `:173`: add `type Route` to the existing top-level import
   (`import { expect, test, type Locator, type Page, type Route } from "@playwright/test";`) and change line 173 to
   `const fail = (route: Route) => {`.
2. `e2e/hel2108-folder-move-error.spec.ts:14`: drop `timeout: 60_000` (keep `mode: "parallel"`) to follow design.md D7.
   If a test does need longer, keep it only with a comment naming that test and its measured duration.
   Re-run the full spec green after both edits, with lane `DATABASE_URL` and 2 workers, and refresh `evidence/green.txt`.

### Non-blocking Suggestions
- The `neighbour` "not followed by an error row" assertion is never exercised red, because table order puts the
  neighbour before the moved item. You may note in the evidence or a comment that it is a redundant guard, or drop it.
  The right-item proof rests on the moved item's following row plus the single-extra-row count.
- Prefer raw (ANSI-stripped) Playwright output over hand-condensed summaries in future evidence files.
