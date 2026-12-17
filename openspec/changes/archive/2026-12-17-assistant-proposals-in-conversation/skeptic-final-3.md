## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD `b56d6ede54cdfaf413a4f7070b8a56237ab3cc46` against live base `0d0471b64ec8043b091af3e4c476ec68a198098c`.

### What I verified (with evidence)

Gates I ran myself:

- `hel2043` + `hel2042` e2e with `HELIO_REFRESH_MATRIX=1`: 179 passed, 0 failed, 0 flaky, 1 skipped (JSON reporter).
- Jest on the changed areas: 354 suites, 2922 tests, all passed. I did not run the full jest suite.
- Backend specs for the outcome, patch, proposal and conversation-route code plus `RlsPolicyGuardSpec`: 372 passed. I did not run the full backend suite.
- typecheck, lint, format, `check:schemas`, `check:spec-structure`, `check:openspec`, `check:migration-versions`, `check:tokens`, `check:e2e-types`, `check:scala-quality`, `check:repo-integrity`: all exit 0.

In the running app and against its API (own throwaway probes, not the committed specs):

- Apply once: 8 parallel applies gave one 200, seven 409 and exactly one panel. No CSRF header: 403. Signed out: 401. Another user: 404 on apply, reject and read.
- Layout, rename and panel create applied over the open board: the server layout was the same right after and 42 s later; the page wrote nothing over it.
- Chart and metric config applied over the open board at 1280 and 390: right at once and after a reload.
- Deleting the panel that is open in fullscreen closes the view and removes the panel.
- Card states looked at in screenshots: patch undecided dark/390, failed light/390, applied dark/1280; dashboard undecided and failed dark/1280, rejected light/390. They fit the sibling chat UI in both themes. I found no visual reason to block.

Mutations (each restored, tree clean after):

| Mutation | Caught by |
| --- | --- |
| `refreshHeldOutputs()` not called | 6 jest tests |
| reconcile uses the dashboards held after the request instead of before | 1 jest test |
| newest-read guard removed in `useOutputMeta` | 3 jest tests |
| `claim` may retake an `applying`/`applied` row | 1 backend test (the claim race) |
| `notifyEditsApplied()` not called | no jest test. A default-run e2e test covers this behaviour (Home follows a pipeline rename); I did not run it against the mutation |

Not verified: Ctrl+Z layout undo after an applied panel create (my probe could not drag the handle). Lost response, refresh during an apply and the two-tab UI were checked only through the committed e2e tests.

### Verdict: REFUTE

### Change Requests

1. **After an apply, the app's list of all Outputs stays old, so a later dashboard card shows a false warning. MEDIUM, blocking.**
   - What happens: open any dashboard proposal card (or the command palette) once, then apply a patch that creates one Output and renames another. A later dashboard card bound to those Outputs shows "an existing Output" and **"Bound Output not found in this workspace"** for the new one, and the old name for the renamed one. Both statements are false; Apply then succeeds.
   - The command palette in the same session does not find the created or renamed Output, and still lists a deleted Output and the old name. A page reload corrects it.
   - Reproduced: card 2 of 2 runs; palette 2 of 2 probes (from chat and from the pipeline page), and again in both card runs.
   - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2043/evidence/.concertino/scratch/HEL-2043/sk3/sk3-P1-head.png` and `.../sk3/sk3-PAL-Renamedout.png`.
   - Cause: `frontend/src/features/patchSets/state/refreshListsForEdits.ts` (the pipeline/step/Output branch) re-reads pipelines, held Outputs and the open pipeline's Outputs, but never `outputs.allItems`. `useDashboardProposalReviewData.ts:38-44` loads that list only while it is `idle`, and `useResourceIndexing.ts:88` only while `idle` or `failed`.
   - Branch or main: the load-once code is on main too (read in main's `ProposalReviewPage.tsx` and the unchanged `useResourceIndexing.ts`; I did not run main). It blocks here because this branch makes the card the place where people decide (AC1), puts several proposals in one conversation, and makes this function the one place that refreshes what an apply made stale.
   - Fix: in that branch, dispatch `fetchAllOutputs()` when `outputs.allStatus` is not `idle`. I tried exactly that line and reverted it: the card showed "Fresh output" and "Orders renamed" with no warning, and the palette was right for create, rename and delete (`.../sk3/sk3-P1-trialfix.png`). Add a jest test for it, covering both an apply ("all") and an Undo's edits.

2. **The two command palette tests cannot fail, and the matrix records their result as correct. MEDIUM, blocking, this branch. Fix with 1.**
   - `e2e/hel2043-output-board.spec.ts` (the "command palette" tests, about lines 133-195) assert `getByRole("option", { name: after })`. The palette always adds its own row `Ask the assistant: "<query>"`, which matches. Even a name nobody created gives one match, and both tests passed in my grid run while the palette was wrong.
   - Match the Output's own row only (exclude the "Ask the assistant" row), and show the tests red without fix 1. Add a deleted Output.
   - Correct `refresh-matrix.md` lines 254 and 268 (cell 10), which say the palette needed no change, and add a row for the dashboard card's Output names.

### Non-blocking notes

3. **A dashboard that is not on screen shows an Output's old settings when you go back to it inside the app, and after a reload. MEDIUM, also on main, do not block.** This is HEL-2172, but that ticket says opening it from inside the app is correct, and I found it is not (every probe run, metric and chart). Control: with main's `useOutputMeta.ts` and main's cache behaviour put back, all six cases were still old, including an ordinary Output save that uses no apply code; the branch does not touch `dashboards/tabs/`. The stored browser copy puts the old settings back (`warmRestore.ts`, `seedOutputMeta`). Update HEL-2172's description with the in-app case.
4. **Opening the launcher over a board sent 5 preview requests in the dev build. LOW, this branch, do not block.** Development mode doubles some of them; from reading, about 2 per open in production, which I did not measure.
5. On a two-row metric panel at 1280 the label overlaps the footer. LOW; I did not compare it with main. Do not block.
