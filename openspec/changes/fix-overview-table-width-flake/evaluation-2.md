## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `b57608aeef71303ebaa2e9488e26e1d9c802d784`. Base `4f6e98b31`, three commits. This cycle's change is commit `b57608aee`: a font wait in the no-folder test, corrected comments, design.md D4, tasks section 4, and new evidence.

Evaluator evidence, persisted under `/home/matt/Development/helio/.concertino/runs/HEL-2143/evidence/.concertino/scratch/HEL-2143/`:

- `eval2-probe-fontwait.cjs` and `eval2-probe-fontwait.txt`: the spec's font-wait predicate, copied verbatim, evaluated in a fresh context with healthy fonts and with font requests aborted.
- `eval2-e2e-fullspec.txt`: the whole spec file.
- `eval2-e2e-repeat10.txt`: the target test with `--repeat-each=10`.

All runs used the lane servers, started with start-servers.sh in the same command as the `helio_hel2143` DATABASE_URL and DB_USER. The servers were stopped afterwards with stop-servers.sh.

### Phase 1: Spec Review — PASS

- **AC1 (name the cause):** met. H1, the relative-time label, sets the pipelines width, and CI's 699 is the "7 seconds ago" label (my cycle-1 probe). H4, the font load state, is a second contributor: the fallback face measures 705. H2 and H3 are ruled out. All of this is recorded in design.md D4 and in the spec comment.
- **AC2 (fix the cause):** met. The clock is fixed to the server `updatedAt` + 5 s, and the width is read only once the table cells' primary web font has loaded. The pipelines table is content-sized by design, so the fix belongs in the test and no product CSS needs to change.
- **Mutation proof:** the patches are now written down in `evidence/mutations.md`. Widen gives 712 and narrow gives 694, both failing the width assertion. Blocking fonts fails the font wait.
- **AC3:** met. `green-repeat20-with-font-wait.txt` is raw Playwright list output: 40 tests on 2 workers, 20 at 375 px and 20 at 390 px. It shows 40 passed, 0 failed, and pipelines measured 700 on all 40 runs. The whole file ran once: 12 passed.
- **Tasks:** 1.x to 4.x are all ticked and match the diff.
- **Standing constraints:** C1 holds. The clock is anchored to the server `updatedAt`, set after login, in the no-folder test only. C2 holds: the target test was narrowed with grep for the repeat-20, and the whole file also ran once.
- **Scope and contracts:** no scope creep. No product, schema or contract change.

### Phase 2: Code Review — PASS

Gates I ran myself:

- `npx eslint --max-warnings=0 e2e/hel2078-overview-widths.spec.ts` gives 0 problems.
- Root `npm run lint` fails only on the 24 known errors in gitignored `scripts/concertino/**` (CON-313). It reports 0 errors in any other file.
- Each of these exits 0: `typecheck`, `check:e2e-types`, `format:check`, `check:openspec`, `check:spec-structure`, `check:repo-integrity`, `check:e2e-evidence-paths`, `check:e2e-user-cleanup`, `check:e2e-guard-boot-wait`, `check:eslint-ts-rules`, `check:api-url-guard`, `check:no-credential-leak` and `check:tokens`.
- I did not re-run `npm test` this cycle. It passed in full in cycle 1, and this cycle's diff touches only an e2e spec and openspec markdown, which Jest does not load.

The font wait does what it claims. I ran its exact predicate in my own probe:

| Width | Healthy fonts, fresh context, first navigation | Font requests aborted |
| --- | --- | --- |
| 375 px | Immediately: predicate `false`, `document.fonts.status` "loading", width 705. After polling: `true`, width 700. | Immediately: `false`, width 705. Still `false` after polling for 5 s, width 705. |
| 390 px | Same as 375 px. | Same as 375 px. |

So the wait blocks while the fallback face is shown and opens once the web font is applied. It cannot pass while fonts are blocked, which matches the executor's `mutation-block-fonts.txt`: received false at both widths, failing at the poll at spec line 196.

My own e2e runs:

- Whole spec file, 2 workers: 12 passed.
- Target test, `--repeat-each=10`, 2 workers: 20 passed. Pipelines measured 700 on all 20 runs, 10 at each width.

Hook skip (CON-185): `b57608aee` says that `-n` was used and why (CON-313), as both earlier commits did. My runs above cover the hook's content checks for this diff.

Code quality:

- The predicate is commented: it checks only the primary family because the `... Fallback` metric faces stay unloaded by design.
- The poll message names what it waits for.
- No dead code, no type escape hatches.
- The spec file is 239 lines, under the ~400-line limit.

### Phase 3: UI Review — N/A

None of the changed files is in a trigger path. The changes are in `e2e/**` and `openspec/changes/**` only.

### Overall: PASS

### Non-blocking Suggestions

- The branch is behind main (`b21449188`). The orchestrator has said it will merge from main before the final gate.
- The comment says the 699 is because "'7' is narrower". That is the likely reason but it was not measured per glyph; "the '7 seconds ago' label measures 699" would state only what was measured.
- The evaluator probes added throwaway users to the lane DB `helio_hel2143` only: 8 in cycle 1 and 4 in this cycle. That DB is dropped at Delivery.
