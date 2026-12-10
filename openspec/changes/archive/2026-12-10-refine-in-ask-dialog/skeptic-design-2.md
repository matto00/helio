## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD fdca1a0760b196cebe39675f5ba0dfd663c4725a. The change dir is untracked, so there is no code diff yet. I reviewed it cold against the live tree. I read the round-1 report only to check that its findings are closed, and I verified each one again myself.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=feature/refine-popover-drop-conversation-button/hel-2032`.
- **C1 / owner ruling followed.** The ticket's owner ruling, the proposal, design D3 and the ADDED spec requirement all name the same surface: `BottomSheet` size `md`, which is a centred dialog above 768 px and the swipe sheet at or below it. There is no popover and no drawer. `AskDrawer.tsx` really is `<BottomSheet open size="md" onClosed=...>` plus a `restoreFocusSelector` effect, so "the ask's presentation" refers to something real.
- **AC trace (plan level):**
  - AC1: D1 and spec `dashboard-meta-row` ("No conversation trigger at any width") cover the toolbar. `chat-quick-launcher` exempts the dashboard view. D2 and task 4.3 cover rail reachability.
  - AC2: D3 and the ADDED requirement give the order form → status → result → error, which matches `AskPanel.tsx` (form, sr-only `role="status"`, answer, `InlineError variant="banner"` with `onRetry`). Same width: no feature CSS sets a width.
  - AC3: D5 and task 4.3 cover a new e2e for preview → Review & apply → apply → undo. `grep -rn 'Refine with|refinement' e2e` shows that no refine e2e exists today (only `hel666`, which is quarantined, and a comment in `hel1773`), so "existing e2e pass" reduces to the unit suite plus the new spec.
  - AC4: task 4.5 covers light/dark at 1280 and 390 px.
- **Round-1 CRs are closed (verified again):**
  - CR1: the `chat-quick-launcher` delta exists.
  - CR2: the `mobile-bottom-nav` delta exists.
  - CR3: the `refinement-chat-surface` delta has MODIFIED blocks for all three drawer requirements.
  - CR4: the result is below the form in the proposal, D3 and the spec.
  - CR5: retry re-sends the last message. There is no retry for InvalidProposal. Review & apply is hidden while pending and shown in idle and error.
  - CR6: D3a and task 3.5 list every file. `grep -rln 'RefinementChatDrawer|refinement-drawer'` outside the archive returns exactly the files D3a names, plus the living spec and this change dir.
- **Delta headers match the base specs exactly**, so the archive will apply cleanly. I compared the `### Requirement:` lines of all four base specs. Each MODIFIED block carries every base scenario: quick-launcher 4/4, meta-row 9 plus 1 added, mobile-bottom-nav 6 plus 1 added, refinement 1/2/1. No scenario is silently dropped. `openspec validate refine-in-ask-dialog --type change --strict` prints "Change 'refine-in-ask-dialog' is valid".
- **Code premises hold:**
  - `CommandBar.tsx:65` `onDashboardView = isDashboardViewPath(...)`, and `sections.ts:168` covers `/dashboards` and `/dashboards/*`.
  - The assistant button is at `CommandBar.tsx:232-241`.
  - Meta row: the kebab item is at `DashboardMetaRow.tsx:129`, the button at 131-140, and the `kebabItems.length > 0` gate at 230.
  - `usesDashboardMetaRow` excludes the phone shell, so the phone dashboard toolbar is `CommandBar` (D1 is correct).
  - `isOverlayOpen` (`shortcuts.ts:116`) matches `dialog[open]`, so a BottomSheet keeps blocking shortcuts as the drawer's `aria-modal` did (D3a's rewording is correct).
  - `BottomSheet` uses `fadeSheet` for subtle motion (`BottomSheet.tsx:74`).
  - DESIGN.md cites the drawer at 201, 484, 1502 and 1753, as the design says.
- **Docs and tests to update:** the unit tests and e2e files that name the trigger (`grep -rln 'Open assistant|Refine with AI'`) are all in tasks 4.1 and 4.2. `BuiltInCommandActions`/`builtInActions` (the palette action) are rightly left alone.
- **Contract:** frontend only. No API or schema change, so no schema delta is needed.

### Verdict: CONFIRM

The artifacts are internally consistent, follow C1, cover every AC with a task and an acceptance signal, and have no placeholders. The notes below are implementation hazards the executor should take into account. None of them is a defect in the plan.

### Non-blocking notes

1. **Retry cannot re-fire through `useRefinement` as it is today.** Its effect deps are `[active, target.kind, target.id, message, conversationId]` (`useRefinement.ts`). Setting `submittedMessage` to the same string does not re-send. The proposal lists `useRefinement` as a non-goal, so the executor needs either a component-level toggle (null, then re-set) or a minimal attempt key added to the hook. Adding the key is acceptable, but it should be stated in `files-modified.md` rather than hidden. Task 1.4's "banner retry re-sends the last message" test must assert a **second POST**, not only that the banner disappeared.
2. **The error state must accept a fresh submit.** Today `handleSubmit` returns early unless `phase === "idle"`, and the textarea is `disabled={phase !== "idle"}`. With "Try again" gone and InvalidProposal getting no retry, keeping those guards leaves InvalidProposal with no way forward except close and reopen. Follow the ask form: disable only while pending. Add an explicit assertion to 1.4 that edit-and-submit works after InvalidProposal.
3. **Focus restore on phone.** `KEBAB_TRIGGER_SELECTOR` (`DashboardMetaRow.tsx:38`) is scoped to `.dashboard-meta-row`. When Refine opens from the phone `CommandBar` kebab, the selector must match that trigger instead. Use a selector per opener, or one that matches either.
4. **Retry on non-retryable errors.** A 403/429 tier or limit error (`errorKind` null, raw server message, as in `tier-gated-assistant-access`) would get a retry button under "retry for everything except InvalidProposal/BudgetExceeded", and re-sending fails the same way. Consider the ask's `askErrorRetryable` notion.
5. **Residual "drawer" wording** that the plan does not list:
   - `refinement-chat-surface` Purpose ("a chat drawer"), plus requirement and scenario titles that are kept for header matching (renaming them would need a RENAMED block);
   - `tier-gated-assistant-access/spec.md:137`, `patch-set-apply/spec.md:293,346`;
   - the comments `navDestinations.ts:73` ("the header's 'Open assistant' button" is now only on non-dashboard routes) and `Modal.css.test.ts:106`.

   These are cosmetic. Also, task 3.5's "grep shows no `RefinementChatDrawer` outside archive" will still hit `openspec/specs/refinement-chat-surface` and this change dir until the change is archived. Scope the grep to code and docs.
