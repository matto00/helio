## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 790fe00d66e92e196b963a2f8d52114c40564de3 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Code claims in design.md Context: all true.**
  - `ui/liveOutput/LiveOutputColumn.tsx:74-75`: `coalesced = useIdleCoalesced(fresh)`; `shown = coalesced.selectedStepId === selectedStepId ? coalesced : fresh`. So only a step change bypasses the coalescing.
  - `LiveOutputColumn.tsx:121-122,206-211`: the picker options come from `shown.page.draftOutputs`, and the displayed Output is `resolveDisplayedOutput(shown.page.draftOutputs, ...)`. A stale `shown.page` therefore lists and renders a deleted Output, whatever the preview client returns.
  - `hooks/useIdleCoalesced.ts`: QUIET_MS 250, MAX_WAIT_MS 1500, IDLE_TIMEOUT_MS 200. jsdom has no `requestIdleCallback`, so the hook falls back to running it synchronously after the timer.
  - `state/liveOutput/resolveDisplayedOutput.ts`: the fallback order is picked, then the selected step's Output, then `outputs[0]`. This matches the spec delta's "resolve as for any missing pick".
  - `LiveOutputColumn.test.tsx` is 471 lines. It already uses fake timers and `rerender` for coalescing tests (lines 296-361), so D4's harness is feasible.
- **The evidence supports a transient cause (A), though the design does not mention it.** HEL-1895 `existing-light-page.png` shows "Revenue" with the "updating" marker. `existing-dark-page.png` was taken at the same point of the same flow and shows "Costs" with "live", which is correct. `created-light-page.png` is stale like existing-light. The same path is stale in one run and correct in another, which points to a timing window, not a stuck state. A stale picker *option list* can only come from a stale `shown.page`: options are synchronous page state, not preview-client output. So D1's picker-options reading discriminates cleanly between the coalescing lag and a preview-client cause.
- **D1 probe is sound.** Readings at alert time and at +3 s separate transient from persistent. The delete-only control separates "refusal" from "deletion". If B, the instrumentation step plus ESCALATION for product calls follows systematic-debugging.md. The jest red-on-main test then confirms the mechanism.
- **D2 is correct and minimal.** I traced it through `useIdleCoalesced`. While the coalesced value still holds a deleted id, every render uses `fresh`, and the coalesced value later catches up to a value without X. Undo or discard restores X, so no id is absent and the bypass does not fire. A successful save that remaps created-Output client ids also fires it once, which is harmless. Ordinary edits keep the same id set, so the burst requirement (`openspec/specs/pipeline-live-output-column/spec.md:102-108`) is untouched. The rejected alternatives are rejected for sound reasons.
- **AC reading is right.** "Deleted Output never shown, at the next render, including after a refused save" covers the ticket AC and the general deletion case (a superset, and needed because the lag is not refusal-specific). Non-goals keep HEL-1895's notice and backend out of scope. No API or schema change, so no contract delta is needed. The ADDED requirement is the right delta type.
- **Phone:** `ui/mobile/MobilePreviewTab.tsx:112` renders `LiveOutputColumn`, so D4/D5's phone-width condition is met. The phone check is required, not conditional.

### Verdict: CONFIRM

### Non-blocking notes (the executor should apply them; the final gate will check)

1. **Red-on-main needs non-retrying assertions.**
   - On main the stale window is at most about 1.7 s.
   - A Playwright auto-retrying `expect(...).not.toHaveValue/...` (default 5 s) or a jest `waitFor`/`findBy` (default 1 s, real timers) would pass on main once the coalesced value catches up. The "red" would then be vacuous.
   - Jest: fake timers, no timer advance, synchronous `getBy`/`queryBy` assertions only.
   - E2E: a one-shot read (for example `await select.inputValue()` plus the option texts, or `{ timeout: 0 }`), taken immediately after the delete confirms and again right after the alert.
   - After the fix both reads are deterministic, because the bypass applies on the same render.
2. **Repeat the browser probe (3 or more runs per variant).** The HEL-1895 dark run shows a single correct reading at alert time is possible even on main. One run could misclassify the cause. Also record the elapsed time from delete-confirm to alert, to tie the stale window to MAX_WAIT_MS + idle.
3. **Delete-only readings are timed ambiguously** ("the same two readings" with no alert). Take them immediately after the delete confirms and at +3 s.
4. **Mutation.** Besides removing the bypass, consider inverting the comparison direction (fresh ids missing from coalesced). It must also go red, which shows the test pins deletion and not just any id-set change.
5. **Harness duplication.** The new test file will likely copy the ~110-line harness from `LiveOutputColumn.test.tsx`. Prefer a small shared test helper over a verbatim copy.
