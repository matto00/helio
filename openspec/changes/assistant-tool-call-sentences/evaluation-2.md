## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed head: a5466b1fc86099d2249f2e65c85cc4d0f45c58ca. Base: 8480421cd (re-resolved live). Cycle-2 delta reviewed: 0f3495b91..a5466b1fc.

### Phase 1: Spec Review — PASS
- Cycle-1 CR1, CR2 and CR3 are resolved, and so are three suggestions (`aria-describedby` on the Details buttons, `aria-labelledby` on the `<pre>` blocks, and `patch.dashboardId` for panel creates).
- C1 and C2 still hold. The probe showed `X-API-Key`, `auth.*` and `api_token` redacted in Details, and the link href and fenced code untouched.
- The spec scenario "shows 'Orders' and does not contain the id" now fits the bare-name replacement exactly.

### Phase 2: Code Review — PASS
Gates, run fresh by the evaluator:
- lint, `format:check` and typecheck are clean. The executor said it did not re-run `format:check` itself; it passes.
- Full frontend jest: 1224 suites, 12393 tests passed.
- The build passes.
- `AssistantSystemPromptSpec` (`nice -n 19 sbt -J-Xmx3g`): 21 passed, hel1468-guard failed=0.
- The cycle-1 run already covered the root jest suite, which this delta does not touch.

How each change request was addressed:
- **CR1.** `labels.ts` adds `namedPhrase`, which matches a whole trailing word case-insensitively, so "Pipelines of doom" still gets its noun. It is used in `resourceLabel`, `dashboardPhrase` and the pipeline-proposal branch. `unknownParts` drops a trailing "tool".
- **CR2.** `resourceBareName` (name, else type phrase) is used in `nameKnownIdsInText` and `scrubIdTokens`. The e2e and jest expectations were updated.
- **CR3.** The comment and test order are restored. The executor said this had no red; that is correct, since it is a pure reorder.
- **Red evidence.** `red-run-cycle2-jest.txt` shows the new cases failing against the cycle-1 code (doubled noun, full-label scrub, `dashboardId` entry, `aria` links).
- **"Used a tool" expectation.** The executor changed it after the red run (an unknown tool named only "tool"). It is a test of a new edge case, not a weakened assertion. The red file still shows the trailing-"tool" case failing against the cycle-1 code.

File sizes are still all under ~400 lines.

### Phase 3: UI Review — PASS
- Lane servers were started with start-servers.sh and the helio_hel2041 DATABASE_URL in the same command, and stopped with stop-servers.sh.
- The executor's e2e passed 4/4 (390/1280 px, light/dark).
- I re-ran my cycle-1 scratch probe at 390 light and 1280 dark (`/home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/eval1/eval.spec.ts`):
  - Sentences now read "Looked up the Orders pipeline", "Used the some future tool" and `Searched … for "revenue Sales overview report"`.
  - The reply reads "The Sales overview board … feed Revenue by week".
  - No sentence contains an id. No secret appears in the default view or in Details.
  - The Details button has its `:focus-visible` ring.
  - The only console error is the pre-login 401 on `/api/auth/me`, which is unrelated to this change.
- The probe's reply also shows "Orders pipeline pipeline". That is my fixture: the object's real name ("Orders pipeline") followed by the model's own word "pipeline". The bare-name substitution is correct there.

### Overall: PASS

### Non-blocking Suggestions
- A known id that has no name, written after a noun, reads awkwardly ("the dashboard an Output"). This is rare, since most indexed ids carry names. The same index lookup could leave the model's noun alone.
- Details content still mounts inside the polite live log, so it is announced as an addition when opened. This was already true before the change, and the whole log is not re-announced.
