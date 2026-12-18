## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `e5ebd7a0bda8d9b865fc3095b303382b57874c27` (2 commits on base `4f6e98b31`). Diff: `e2e/hel2078-overview-widths.spec.ts` (+15/-2) plus the openspec change dir and its `.txt` evidence. No `frontend/**` or `backend/**` file changed.

Evaluator evidence (persisted, durable):

- `/home/matt/Development/helio/.concertino/runs/HEL-2143/evidence/.concertino/scratch/HEL-2143/eval-probe-labels.txt` (labels 1-15 s)
- `/home/matt/Development/helio/.concertino/runs/HEL-2143/evidence/.concertino/scratch/HEL-2143/eval-probe-labels-2.txt` (labels 7-119 s, fixed-time hold)
- `/home/matt/Development/helio/.concertino/runs/HEL-2143/evidence/.concertino/scratch/HEL-2143/eval-probe-fonts.txt` and `eval-probe-fonts.cjs` beside it (font-state probe and its script)

All probes ran against the lane servers (start-servers.sh with the `helio_hel2143` DATABASE_URL), with the page clock pinned through `page.clock.setFixedTime` to the seeded pipeline's server `updatedAt` plus N seconds. Widths are the unrounded `getBoundingClientRect().width`.

### Phase 1: Spec Review — FAIL

- AC1 (name the cause): **partly met.** H1 (the "Updated" relative-time label sets the width) is correct, and it does explain CI's 699. But the executor never measured the label that gives 699. In my probe, **"7 seconds ago" measures 699 at both 375 and 390 px** (eval-probe-labels.txt and the normal-mode rows of eval-probe-fonts.txt). So the code comment and both commit messages are wrong where they say "2".."9 seconds ago" measures 700. The executor probed 2, 3, 5, 6, 8 and 9 s, never 4 or 7. The executor also ruled out H4 (web-font load timing, design D1) on evidence that cannot show it, because every probe measurement was taken after the font had loaded. H4 is real, as the next point shows.
- AC2 (fix the cause): the pinned clock does fix H1. A fresh context's first navigation measured the table while `document.fonts.status === "loading"`: **705 at "5 seconds ago"**, and 700 after `document.fonts.ready`. With every font request aborted, the fallback face gives 705 at both 5 s and 7 s (eval-probe-fonts.txt, both widths). The fixed test measures as soon as the table and the "5 seconds ago" text are visible. It never waits for fonts, so on a slow runner where the web font is not yet applied, it fails 705 against 700. The `/sources` visit before it makes this less likely (a warm font cache), but nothing guarantees it. This is the "robust on a slow CI runner" question the orchestrator asked.
- AC3: the repeat-20 run is runner-written: raw Playwright list-reporter output, "Running 40 tests using 2 workers", 20 runs at each of 375 and 390 px, "40 passed", no failure marks (`green-repeat20-fixed-spec.txt`). C2 narrowing was used, and the whole file ran once (`full-spec-once.txt`, 12 passed). Met.
- Tasks 1.1-3.3 are all ticked. Task 1.2 asked for `document.fonts.status` to be logged. It was logged, but only after the font had loaded, so it supports nothing about H4 (see above).
- Standing constraints: C1 holds. The clock is anchored to the server `updatedAt` from `/api/pipelines`, set after `registerAndLogin` and only in the no-folder test. C2 holds.
- No scope creep, no product change, no contract change.

### Phase 2: Code Review — FAIL

Gates I ran myself in the worktree after `cd frontend && nice -n 19 npm ci`:

- `npx eslint --max-warnings=0 e2e/hel2078-overview-widths.spec.ts`: 0 problems. Root `npm run lint`: exit 1 with 24 errors, every one under gitignored `scripts/concertino/**` (CON-313), none in the diff.
- `npm run typecheck`: pass. `check:e2e-types`: pass. The executor did not run these; I did.
- `npm run format:check` and `prettier --check` on the changed files: pass.
- Every other pre-commit hook step (34 steps from `check:repo-integrity` through `check:e2e-shard:selftest`): all exit 0.
- `npm test` (3 workers): root 134 suites / 1382 tests passed; frontend 1332 suites / 13397 tests passed.
- `npx playwright test e2e/hel2078-overview-widths.spec.ts --workers=2` (lane DB): 12 passed. The no-folder pipelines table measured 700 at both widths.
- Hook skip (CON-185): both commits say `-n` was used and why (CON-313). My runs above confirm the other hook steps pass on this diff.
- Mutation proof (orchestrator point b): `mutation-widen-712.txt` and `mutation-narrow-694.txt` are runner output. Each shows the fixed assertion (`spec.ts:208`) failing, Expected 700 against Received 712 or 694, at both widths. Met. The mutation patches themselves are not recorded (non-blocking).
- Fixed-clock hold across ticks (orchestrator point a): `setFixedTime` keeps `Date.now()` in the page at the pinned instant while real time passes (`fixed-holds now1-base=119000 now2-base=119000` across a real 3 s wait, eval-probe-labels-2.txt). A `useNow(60_000)` tick therefore re-renders the same label. Held.
- Findings:
  1. Correctness/robustness: `e2e/hel2078-overview-widths.spec.ts:186-200`. The pipelines width is read with no wait for web fonts. The fallback face gives 705 at the pinned label (evidence above).
  2. Readability/accuracy: `e2e/hel2078-overview-widths.spec.ts:152-153` and `:159-160` state that "2".."9 seconds ago" measures 700 and that "the 2..9 s range" gives 700 "whatever the runner's speed". "7 seconds ago" measures 699, the very value CI received. The comment should name 699 as "7 seconds ago" and stop claiming a uniform 2-9 s range. Seen at that probe: "1 minute ago" 687, "13".."21 seconds ago" 704-705.

### Phase 3: UI Review — N/A

No trigger path changed (`e2e/**` and `openspec/changes/**` only; none of `frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`).

### Overall: FAIL

### Change Requests

1. `e2e/hel2078-overview-widths.spec.ts`, no-folder test, before the `.evaluate` that reads `offsetWidth` (around line 190): wait for web fonts, e.g. `await page.evaluate(() => document.fonts.ready)`, then assert `document.fonts.status === "loaded"`, so the width is never measured in the fallback face. Evidence: eval-probe-fonts.txt (fallback 705 at "5 seconds ago", 700 once the font has loaded). Proof is required: one runner-written run that aborts font requests (for example a temporary `page.route` on font files, or `HELIO_E2E_WEB_FONTS_LOCAL=0` with the font hosts blocked) must fail the font wait or the width assertion, and must not silently pass. Then re-run the targeted `--repeat-each=20` at both widths with 2 workers.
2. `e2e/hel2078-overview-widths.spec.ts:149-160`: correct both comments. Record that CI's 699 is the "7 seconds ago" label (single digits are not all 700, because "7" is narrower). Replace "inside the 2..9 s range where ... the width is 700, whatever the runner's speed" with the true reason the value is stable: the clock is fixed, so the label is always "5 seconds ago". Also say that fonts must have loaded (CR1).
3. Update design.md or tasks.md (task 1.3, or a note) to name the second contributor (H4: font load state), so the planning record matches the final behaviour.

### Non-blocking Suggestions

- Record the widen/narrow mutation patches next to their runner output, so the exact geometry change can be read later.
- The branch base is `4f6e98b31`, and main has moved (`b21449188`, HEL-450). Merge from main before the final gate, as the brief requires.
- The evaluator probes registered 8 throwaway users in the lane DB `helio_hel2143` (ids in the persisted probe outputs). The lane DB is dropped at Delivery, and nothing touched the shared dev DB.
