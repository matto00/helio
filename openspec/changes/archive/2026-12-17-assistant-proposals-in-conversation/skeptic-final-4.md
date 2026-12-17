## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed HEAD `0f9ee90809611eea84f157e5e3339532c078e168` (clean tree), against the live base `22acce0707fd27c80b05e2d9e74e1e39c8c0baf9`
(origin/main from `resolve-review-base.sh`, freshly fetched; origin/main is an ancestor of HEAD). Everything below is from my own runs.

### What I verified (with evidence)

**Head and the doc-only commit.** `0f9ee9080` changes only `.claude/skills/helio-api-contract/SKILL.md` (V161 to V162),
`files-modified.md`, `refresh-matrix.md` rows 254 and 268, and adds `evaluation-10.md`. No code. The two rows now say the palette list
was stale before 7ba51fccf and is re-read by `refreshAllOutputs` now. Both evaluation-10 doc items are closed.

**Migration ledger.** The branch has `V160`, `V161__password_reset_grants.sql` (main) and `V162__assistant_proposal_outcomes.sql`.
origin/main (after a fetch) ends at V161. V162 is FORCE RLS with an owner policy, and cascades from conversations and users.
`e2e/support/userCleanupCore.cjs` needs no change because the FKs cascade.

**Acceptance criteria (Part A, per the owner's split-a-b ruling in ticket.md):**
- AC1, review, apply and reject in the conversation. `ProposalCard` is placed after the turn that proposed it (`ActiveConversationPanel.tsx`).
  It uses the HEL-2042 summary bodies (`ProposalReviewBody`, `PatchSetReviewBody`) and has Apply, Reject and Open full size (a dialog).
  Screenshots: `.../sk4/B-undecided-dark-1280.png` and `.../sk4/B-details-light-1280.png`.
- AC2, the outcome is recorded and survives a refresh. Outcomes are stored in the `assistant_proposal_outcomes` table and returned as
  `proposalOutcomes` on every conversation response. My own probe passed at 390/1280 in light/dark: applied, then reload, still
  "Applied" with the link. A second probe passed in light 390 and dark 1280: a failed apply, then reload, still the alert; then Reject,
  reload, "Rejected" and no Apply button.
- AC3, a link to what changed. After a reload the card links to the dashboard. I followed the link and the board showed "Orders table"
  (all four viewport/theme runs). Patch: a link to the pipeline (`.../sk4/A-after-undo-click.png` shows it).
- AC4. `/proposals/review` exists only in DEV (`AppRoutes.tsx`, `sections.ts`). Production reviews happen in the conversation, with a
  full-size dialog. `/patch-sets/review` stays only for `RefinementDialog` (design D10, accepted at the design gate).
- AC5, every kind. The server handles all four kinds. In the UI the card covers dashboard and patch; pipeline and combined keep the
  old hand-off and are HEL-2156's (Part B), as the ticket states.
- Folded notes: the chevron on Show details (seen in screenshots), the `sort` comment in `helio-mcp/src/apiTypes/panels.ts`, the nested
  `config` summary (`summaryFormat.nested.test.ts`), and the Outputs list-load failure (unchanged since skeptic-final-3).

**C12, exactly once (my own runs):**
- Backend: `nice -n 19 sbt -J-Xmx3g "testOnly *AssistantProposalOutcome* *AssistantPatchProposal* *RlsPolicyGuardSpec *AssistantProposalLinksLookupSpec"`
  on the lane DB passed 211 tests with 0 failures. That includes the latched apply, the claim race with both requests held inside the
  window, failure after the first write (terminal) versus before any write (retryable) with resource counts, and RLS in a NOBYPASSRLS
  session.
- In the running app, all 4 combinations of {390, 1280} and {light, dark}: a double-click on Apply sent exactly 1 apply POST. A second tab
  on the same conversation, after the first tab applied, shows "Applied", and `/api/dashboards` holds exactly one board with that name.

**Skeptic-final-3 fixes, verified independently:**
- CR1 in the app:
  - A patch that renames one Output and deletes another, with the palette opened before the apply. After the apply the palette's
    own-row match finds the new name, and neither the old name nor the deleted Output (`.../sk4/A-palette-after-apply.png`).
  - An Output create at 390 light: the palette finds it after the apply and no longer finds it after Undo
    (`.../sk4/A2-palette-after-undo.png`).
  - The committed `hel2043-card-output-names` cell passed in my matrix run.
- CR1 mutation: I removed the `refreshAllOutputs` dispatch in `refreshListsForEdits.ts`. jest `refreshListsForEdits*` then failed 5 of
  11. I restored it with `git checkout` and the tree was clean.
- CR2: `outputRows` in `e2e/support/hel2043-palette.ts` leaves out the "Ask the assistant" row. My own probe used it and checks
  absences that would fail on a stale list.

**Gates I ran:**
- e2e: `e2e/hel2043-*` + hel2042 + hel666 with `HELIO_REFRESH_MATRIX=1`, 2 workers, lane DB: **181 passed, 1 skipped, 0 failed** in
  12.6 min. The skip is the expected `dashboard-delete` late-answer cell.
- jest, the changed areas (73 suites, 570 tests): all passed.
- `typecheck` and `lint`: exit 0.
- Not rerun: the full jest suite, the full `sbt testFull` and the static checks. HEAD differs from `9e7a3d0f1` only in docs, and
  evaluation-10 pasted those results as green at `9e7a3d0f1`.

**Visual check (DESIGN.md).** Card screenshots: undecided (dark 1280, light 390), Show details open (light 1280), applied (light 390),
failed (light 390). The card uses the conversation's surface and border tokens and the shared `ui-modal-btn` buttons, and its uppercase
labels match the sibling chat UI. Light and dark match each other, there is no overflow at 390, and the chevron disclosure matches the
tool-step "Details" toggle. I found nothing visual to block on.

### Verdict: CONFIRM

### Non-blocking notes
1. **Undo after a patch that updates or deletes an Output fails with a developer message. MEDIUM-candidate follow-up, also on main.**
   - The "Applied." toast offers Undo for any journaled patch set. For Output update or delete, the Undo shows a raw error: "edit 0: no
     undo path for target.kind 'output' op 'update'; edit 1: ... op 'delete'" (`.../sk4/A-after-undo-click.png`).
   - On main, `PatchSetUndoService.restoreOne` has no Output update/delete path, and `PatchSetReviewPage.tsx` showed the same toast,
     so this is not a regression. This branch moves it into the conversation. Raise it as a follow-up through triage: offer Undo only
     when every edit can be undone, or add the missing restorers.
2. A failed apply's reason can contain a raw Output UUID ("output 00000000-...dead not found", `.../sk4/C-failed-light-390.png`). It is
   readable enough; LOW polish.
3. Skeptic-final-3's notes 3 to 5 (HEL-2172 in-app case, preview requests when the launcher opens, metric label overlap) were not
   re-examined. They are unchanged by this round's diff.

Evidence refs (persisted): `/home/matt/Development/helio/.concertino/runs/HEL-2043/evidence/.concertino/scratch/HEL-2043/sk4/`
(B-undecided-dark-1280.png, B-details-light-1280.png, B-applied-light-390.png, C-failed-light-390.png, A-palette-after-apply.png,
A2-palette-after-undo.png, A-after-undo-click.png).

Process: the probe spec `e2e/zz-sk4-probe.spec.ts` was temporary and is deleted, along with its test-results. The jest mutation was
reverted, and the tree is clean at `0f9ee9080`. I stopped the servers with `stop-servers.sh`; ports 7475 and 10382 are free. No
background process is left.
