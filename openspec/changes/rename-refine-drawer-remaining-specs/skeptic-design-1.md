## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD a894a79a178eb8407c91b28dc2d2ff9faaebc720 (equal to origin/main) with the planning artifacts uncommitted.

### What I verified (with evidence)

- Before count: `grep -rni drawer openspec/specs` gives 20 lines in 9 capabilities: ask-ui 9, authoring-conversation-state 3,
  patch-set-apply 2, and one each in loading-state-pattern, motion-primitives, tier-gated-assistant-access,
  keyboard-shortcut-declarations, conversational-refinement and chat-message-rendering. 7 renamed + 13 kept = 20, as D1 and D3 say.
- Classification:
  - ask-ui: `features/ask/ui/AskDrawer.tsx` exists. Kept correctly.
  - authoring-conversation-state: the text hands off to `/proposals/review` with a `DashboardProposal`, which is the authoring
    flow, not Refine (`/patch-sets/review`). `AuthoringChatDrawer.tsx` was deleted by cf2fce39a (HEL-666). Kept correctly.
  - chat-message-rendering: names `AuthoringChatDrawer`. HEL-2043's delta, read from its local branch, REMOVES that requirement.
- Archive probe (detached worktree, since removed), openspec 1.10.0: change strict validate rc=0; archive rc=0, 7 modified,
  0 added, 0 removed; `validate --specs --strict` 604 passed, 0 failed both before and after. The after grep is exactly D3's 13 lines.
- Delta blocks: the post-archive `git diff` changes only D1's lines and D2's example. The one extra is blank-line normalisation
  by the archive tool in loading-state-pattern (see note 1).
- Truth of the renamed sentences:
  - Server text: `errorCopyFor` defaults to the raw message in `RefinementDialog.tsx`.
  - Subtle: `Modal.css` uses `ui-modal-fade-in`; `BottomSheet.css` uses `bottom-sheet-fade` and an opacity exit.
  - Re-opening a proposal: `useRefinementConversation` rehydrates `latestPatchSet` when the dialog opens.
- "progress indicator" is justified: the pending `<Spinner />` is inside the submit button, so there is no row.
- D2 is justified: the `isOverlayOpen` comment in `shortcuts.ts` says the Refine surface is a native `dialog[open]`. A non-test
  `.tsx` grep for `aria-modal` finds only `MobileNavSheet.tsx:207`, so a rename would be false and the kept example is the only
  true one. WHEN and THEN are unchanged.
- HEL-2066's trap (a dropped scenario title) does not apply: no renamed line is a title.
- Overlap with HEL-2043: its three capabilities do not intersect the six here.

### Not verified

- D4's completeness. My line-level sweep of code and docs was refused by the permission system; the command's path list included
  `scripts/`, which holds an env file. Per the brief I did not retry it. D4 lists text that is NOT changed, so this does not block.
  Task 2.3 must do the check. An earlier permitted file-name listing also shows "drawer" in these files that D4 does not list,
  which 2.3 should classify as former-name or ask-drawer text: `shared/ui/Spinner.tsx`, `features/assistant/ui/MessageTurn.tsx`,
  `ProposalHandoff.tsx`, `QuickLauncherOverlay.tsx`, `features/dashboards/utils/emptyWorkspaceCopy.ts`, `ProposalReviewPage.tsx`,
  `features/panels/ui/detailModal/PanelDetailModal.tsx`, and backend test `RefusalUserTexts.scala`.

### Verdict: CONFIRM

### Non-blocking notes

1. Archive also normalises blank lines in `loading-state-pattern/spec.md` (adds one on each side of `## Requirements`, drops the
   trailing one). Expect these in tasks 2.1 and 3.1; they are not delta drift.
2. `grep drawer` finds one line for conversational-refinement (142) and one each for loading-state-pattern (125) and
   keyboard-shortcut-declarations (130). D1's two-line ranges cover the wrapped phrase, not extra mentions.
3. The code sweep in task 2.3 should name its directories and leave out `scripts/`.
