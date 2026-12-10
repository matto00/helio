## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 740e41b6e279d398c640fbf18964cb572d48893e (base fdca1a0760b196cebe39675f5ba0dfd663c4725a, resolved live).

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (no conversation button, conversations reachable): `DashboardMetaRow.tsx` drops the `assistantButton`, the narrow-tier
  kebab "Open assistant" item and the `onOpenQuickLauncher` prop. `CommandBar.tsx:233` hides the button when `onDashboardView`
  (`isDashboardViewPath`: `/dashboards` and `/dashboards/*`; `/` redirects to `/home`, so nothing is missed). Conversations
  are reachable from the desktop rail ("Assistant" link to `/chat`) and on a phone from Home, then Open assistant, then
  Browse all conversations. Ctrl+J still opens the launcher on the dashboard view (checked live).
- AC2, under the owner ruling and [C1]: `RefinementDialog` is `<BottomSheet size="md" title="Refine with AI">`. It is
  540 px and centred at 1280 px, full width (390 px) as the swipe sheet at 390 px, and no `.refinement-drawer` exists.
  Content follows the ask's order (form, status, result, error) and reuses the `ask.css` form classes.
- AC3 (preview, apply, undo end to end): proven by the new e2e against the real backend (title written on apply,
  reverted on undo, read back over the API). The existing refinement unit tests were moved with their behavioural
  assertions kept.
- AC4 (light/dark, desktop/phone): the e2e runs all four combinations, and I checked by hand as well (see Phase 3).
- Tasks are all ticked and match the diff. The planning artifacts reflect what was built. `openspec validate` passes.
- [C1] is honoured: no toolbar popover and no side drawer.
- Known deviation (red tests not committed on their own; the pre-commit `tsc` hook refused a commit that imports a
  missing module): accepted. No `-n` bypass was used. The red output is kept in `evidence/red-unit.txt`. The new tests
  are direct absence and state assertions that I read and found able to fail (for example, `CommandBar.test.tsx`
  asserts "Open assistant" is absent on `/dashboards` and `/dashboards/d1` and present on `/pipelines`). I did not
  re-run the mutations: the evaluator never modifies code. `evidence/mutations.txt` remains the executor's claim.

### Phase 2: Code Review — PASS
Gates, my own fresh runs in WORKTREE_PATH after `npm ci`:
- `npm run lint`: clean, zero warnings.
- `npm run typecheck`: clean.
- `npm run format:check`: clean.
- `openspec validate refine-in-ask-dialog --type change`: valid.
- jest (3 workers) on the touched suites (RefinementDialog*, useRefinement, refinementService, DashboardMetaRow*,
  DashboardFreshness, AppShell.dashboardMetaRow, CommandBar, MobileNavSheet, shortcuts, Modal.css, AskDrawer, AskPanel,
  QuickLauncherOverlay, ProposalHandoff, navDestinations, Spinner): 28 suites, 288 tests, all passed.

Code:
- File sizes are all under about 400 lines: RefinementDialog.tsx 188, useRefinementConversation.ts 151,
  RefinementDialog.test.tsx 205, the conversation test 139, fixtures 115, the e2e spec 191, App.tsx 389 (it shrank).
- DRY: the focus-restore effect was extracted from `AskDrawer` into `shared/chrome/useRestoreFocusAfterClose.ts` and
  both components use it. The ask form CSS is reused, not copied. `RefinementDialog.css` uses tokens only
  (`--text-sm/xs`, `--space-2`, `--app-text-muted`) and sets no width.
- Behaviour preservation: `useRefinementConversation` reproduces the drawer's single-effect rehydrate, the
  dashboard-switch reset, the follow-up, Review & apply and the budget reset line for line. Two changes are intended
  and named in the design: retry now re-sends the last message (`attempt` key plus `errorRetryable`), and submit is
  allowed from the error phase. Dropping `useOverlay` is justified in tasks 1.2 (a native modal dialog makes the page
  inert, and `isOverlayOpen` blocks the global shortcuts).
- Retry policy (`refinementService.isRetryable`): no retry for InvalidProposal, BudgetExceeded and 4xx; retry for a
  5xx, ModelFailure and a connection failure. This matches `askErrorRetryable`'s treatment of unavailable, network and
  unknown errors.
- No dead code was left: the `MessagesSquare`, `shortcuts` and `formatCombo` imports were removed from the meta row,
  and lint is clean. No `RefinementChatDrawer` or `refinement-drawer` reference remains outside the one absence
  assertion and openspec.

### Phase 3: UI Review — PASS
Servers: a keyless backend (`e2e-backend.sh lane-start`, lane DB `helio_hel2032`, empty `ANTHROPIC_API_KEY`) plus
`start-servers.sh` on 7464/10371. `assert-phase servers` returned PASS. Both servers were stopped afterwards.

e2e (2 workers, lane DB): `hel2032-refine-in-ask-dialog`, `hel813-mobile-touch-target-floor`,
`hel1773-viewer-grantee-dashboard-viewer-read-only`, `hel1583-glass-nav-light` and `hel1583-glass-nav-dark` (the specs
that pull in `support/hel1583-glass-nav/menus.ts`): **68 passed, 0 failed, 0 flaky**. `hel666` is quarantined by
`testIgnore` and was not counted.

Running app, checked by hand (throwaway lane-DB user, deleted by exact id afterwards):
- 1280 px, dark: the meta row holds Edit layout, Share, Add panel, Appearance and Dashboard actions. There is no
  "Open assistant", and the row is one line (48 px). The rail has an "Assistant" link.
- Refine idle at 1280: a `ui-modal ui-modal--md bottom-sheet refinement-dialog` dialog, 540 px wide and centred
  (x = 370). Focus is in the "Describe a change" textarea.
- Error at 1280 (keyless backend, 503): a banner below the form with Retry, and the message stays in the field.
  The only console error is the expected 503 resource load.
- Escape closes the dialog and returns focus to "Dashboard actions". The close button does the same on phone.
- 390 px, light: the command bar on the dashboard view has no "Open assistant". Refine opens as the 390 px swipe sheet
  with a grab handle and no horizontal overflow. The submit button is 32 px tall, but its measured hit extent is
  44 px through the shared expander. The error banner renders correctly.
- Home at 390: "Open assistant" is present. For a free-tier user it opens the tier-limited assistant notice. The beta
  path (Browse all conversations to `/chat`) is proven by the passing e2e.
- Loading, result and apply/undo come from my own e2e run's screenshots, regenerated in this review:
  - /home/matt/Development/helio/.concertino/runs/HEL-2032/evidence/e2e-evidence/HEL-2032/result-light-desktop.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2032/evidence/e2e-evidence/HEL-2032/result-dark-phone.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2032/evidence/e2e-evidence/HEL-2032/loading-dark-phone.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2032/evidence/e2e-evidence/HEL-2032/applied-light-desktop.png
  - Hand-captured: /home/matt/Development/helio/.concertino/scratch/HEL-2032/eval-*.png (the toolbar and Refine idle
    and error states at 1280 dark and 390 light).

No claim here rests on mtime ordering.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `specs/refinement-chat-surface/spec.md`: the MODIFIED requirement headers must keep the old "drawer" names to match,
  but the scenario titles "A completed turn keeps the drawer open…" and "Closing the drawer or the review page…" could
  say "dialog".
- A 503 "Conversational refinement is not configured" error offers Retry, which can never succeed while the server is
  unconfigured. This is consistent with the ask's handling of `unavailable`, so it is left as is.
- `useRefinementConversation`: when a new message is submitted from the error phase, the previous error stays in
  `useRefinement` state until its effect sets loading. One frame of stale "error" phase is possible. It is not
  observable in tests or by hand.
