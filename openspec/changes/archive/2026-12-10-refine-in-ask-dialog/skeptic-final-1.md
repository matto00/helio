## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 4b87ec99096cbd1216d4aee608d5ec19aad5fdcf (the merge of origin/main 5e4b57e25 / HEL-2028, plus the post-merge
evidence commit). The diff base was resolved live with `resolve-review-base.sh`, giving 5e4b57e256849b9204156b3fd07436c38281a552.
`git diff BASE...HEAD` covers 57 files.

### What I verified (with evidence)

**Ground truth: the code (read in full)**
- `RefinementDialog.tsx` (188 lines) renders `<BottomSheet open title="Refine with AI" size="md" className="refinement-dialog">`.
  The order inside it is: description, then `ask-form` (a FormField whose visible label "Describe a change" is the accessible
  name, plus a primary submit with an inline `Spinner` while pending), then an sr-only `role=status`, then the thread, then
  "Review & apply", then `InlineError variant="banner"`. No `.refinement-drawer` and no `createPortal` remain.
- `useRefinementConversation.ts` (151 lines) keeps the drawer's single rehydrate effect, the dashboard-switch reset,
  sessionStorage, follow-ups, Review & apply and start-new. `retry` bumps `attempt` so the same message is sent again.
- In `refinementService.isRetryable`, InvalidProposal, BudgetExceeded and other 4xx are not retryable; 5xx, ModelFailure and a
  connection failure are retryable.
- `DashboardMetaRow.tsx` no longer has the assistant button, the narrow-tier "Open assistant" kebab item or the
  `onOpenQuickLauncher` prop. `CommandBar.tsx:233` now gates the trigger with `&& !onDashboardView`.
- `useRestoreFocusAfterClose` is extracted from `AskDrawer`. It is shared code now, not a copy.
- `RefinementDialog.css` uses tokens only and sets no width. The `ask.css` form classes are reused.
- Every new or changed file is under about 400 lines. Grepping `frontend/src`, `e2e` and `DESIGN.md` for `RefinementChatDrawer`
  and `refinement-drawer` finds only the absence assertion in `RefinementDialog.test.tsx:27`. Grepping for "Open assistant" finds
  only non-dashboard surfaces (the CommandBar trigger, the palette action, the shortcuts list) and absence assertions.

**Acceptance criteria traced**
- AC1 (no conversation button; conversations reachable):
  - In code, the meta row and the CommandBar no longer render it on the dashboard view (see above).
  - I saw this in the running app at 1280 dark and 390 light (screenshots below).
  - Desktop reaches conversations through the rail's Assistant icon.
  - BETA phone path, done by hand with a throwaway beta user on the lane DB: dashboard, then Home tab, then "Open assistant",
    then "Browse all conversations", which lands on `/chat` with no console errors. This closes the gap left by the evaluator's
    free-tier manual check.
  - Ctrl+J still opens the launcher on the dashboard view (checked live).
- AC2 (the ask's presentation, read through the owner ruling and [C1]):
  - Live at 1280, Refine and "Ask about this panel" are the same centred 540 px dialog with the same header, close, label,
    textarea, hint and right-aligned primary button. Their screenshots match side by side.
  - At 390 it is the swipe sheet with a grab handle.
  - The loading, error and result states are in the e2e screenshots from my own run.
  - There is no side drawer and no toolbar popover, so [C1] holds.
- AC3 (preview, apply and undo end to end): I read the e2e spec.
  - Only `POST /api/refinements` is faked with `page.route`. The patch set is built from that run's real panel id.
  - "Accept & apply" and "Undo" run on the real `/patch-sets/review` page against the real backend.
  - The panel title is read back over `GET /api/dashboards/:id/panels` after apply (contains the refined title) and after undo
    (it does not; "Orders" is back).
  - The test also asserts that nothing was written before apply.
  - So apply and undo genuinely reach the backend.
- AC4 (light and dark, desktop and phone): the e2e loops over both themes and both viewports. I also checked by hand at 1280 dark
  and 390 light.

**Gates (my own fresh runs)**
- `npm run lint` exit 0. `npm run typecheck` exit 0. Root `format:check`: "All matched files use Prettier code style!"
- jest (3 workers, nice 19) on RefinementDialog, useRefinement, refinementService, DashboardMetaRow, AppShell.dashboardMetaRow,
  CommandBar, DashboardFreshness, MobileNavSheet, shortcuts, Modal.css, AskDrawer, AskPanel, QuickLauncherOverlay,
  ProposalHandoff, App.shellCreate and PatchSetReview: **32 suites, 328 tests, all passed.**
- Playwright (2 workers, lane DB `helio_hel2032`, ports 7464/10371) on `hel2032-refine-in-ask-dialog`,
  `hel813-mobile-touch-target-floor` and `hel1773-viewer-grantee-dashboard-viewer-read-only`: **38 passed (1.7 m)**. The
  teardown deleted its 38 recorded users.
- Servers were started with `start-servers.sh` (assert-phase `PASS servers`) and stopped with `stop-servers.sh`.

**Mutations I ran myself.** Each was applied alone, run with targeted jest, then reverted with `git checkout`; `git status` was
clean afterwards.
1. Retry does not re-send (`setAttempt((n) => n)`): 1 failed of 22. This reproduces the executor's mutation 1.
2. New: `useRestoreFocusAfterClose` call removed from `RefinementDialog`: FAIL "RefinementDialog focus > when the opener has gone
   (focus on body), focus returns to the passed trigger selector".
3. New: error banner moved above the form: FAIL "renders form, then status region, then result, then error, in that DOM order".

So the order, retry and focus-restore claims are each backed by a test that can fail.

**The dropped `useOverlay` registration (risk named in the design)**
- Live: with Refine open, Ctrl+J and Ctrl+K opened nothing. Only one `dialog[open]` ("Refine with AI") existed. That matches the
  claim in tasks 1.2.
- Escape closed it and focus landed on "Dashboard actions". The phone close button also closes it.

**HEL-2028 interplay**
- HEL-2028 touched none of `app/`, `features/ask`, `shared/chrome` or the toolbar files. Its dashboards changes are the slice,
  warm listeners and the public viewer.
- After the merge, the "Dashboard actions" kebab lists only "Refine with AI" for an owner at 1280.
- The full post-merge jest result (1145 suites) is the executor's pasted claim; my targeted re-run covers the touched suites.

**Persisted visual evidence**
- /home/matt/Development/helio/.concertino/runs/HEL-2032/evidence/.concertino/scratch/HEL-2032/skeptic-refine-idle-dark-1280.png
- /home/matt/Development/helio/.concertino/runs/HEL-2032/evidence/.concertino/scratch/HEL-2032/skeptic-ask-compare-dark-1280.png
- /home/matt/Development/helio/.concertino/runs/HEL-2032/evidence/.concertino/scratch/HEL-2032/skeptic-toolbar-light-390.png
- /home/matt/Development/helio/.concertino/runs/HEL-2032/evidence/.concertino/scratch/HEL-2032/skeptic-beta-phone-launcher.png
- /home/matt/Development/helio/.concertino/runs/HEL-2032/evidence/e2e-evidence/HEL-2032/result-light-desktop.png
- /home/matt/Development/helio/.concertino/runs/HEL-2032/evidence/e2e-evidence/HEL-2032/error-dark-phone.png
- /home/matt/Development/helio/.concertino/runs/HEL-2032/evidence/e2e-evidence/HEL-2032/loading-light-phone.png

No claim here rests on mtime ordering.

Cleanup: I created one throwaway user, df1df2ab-f5b4-4eb6-9c41-c9465b03f5ee, on the lane DB. I deleted it by exact id and email
using the project's `buildUserDeleteSql`; a count afterwards returns 0. The worktree is clean and nothing was committed.

### Verdict: CONFIRM

### Non-blocking notes
- The QuickLauncher composer clips at 390 px: the "Send" button is cut off at the right edge (skeptic-beta-phone-launcher.png).
  This ticket changed only a comment in `QuickLauncherOverlay.tsx`, so the clipping comes from earlier work. It matters more now
  because this launcher is the phone path to conversations. It is worth a Platform Readiness polish ticket.
- The spec scenario "Assistant reachable from a dashboard" says `/chat` opens "with the user's conversations listed". The e2e
  asserts only the composer on a user who has no conversations. That is weak but adequate.
- The evaluator's notes still apply: two delta-spec scenario titles still say "drawer". A 503 "not configured" error offers a
  Retry that cannot succeed (this is consistent with the ask).
