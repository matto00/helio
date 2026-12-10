## Context

The dashboard view's toolbar is `DashboardMetaRow` on the desktop rail shell and `CommandBar` on the phone shell
(`usesDashboardMetaRow(pathname, isPhoneShell)` in `App.tsx`). Both carry:

- a speech-bubbles `MessagesSquare` IconButton, accessible name "Open assistant", that opens the quick launcher
  overlay (`QuickLauncherOverlay`, the conversation surface). The meta row also moves it into its "Dashboard actions"
  kebab as an "Open assistant" item at the narrow tiers (`shareInKebab`).
- "Refine with AI" (owner/editor only, `canEdit`), a kebab item that opens `RefinementChatDrawer`: a portalled
  `<aside role="dialog">` side drawer plus a backdrop button, registered with `useOverlay`.

The ticket asked for Refine to open "as a popover anchored to the toolbar, the way 'Ask about this dashboard' does
today". Premise check (`.concertino/runs/HEL-2032/evidence/premise-validation.md`): HEL-2031 removed the toolbar
ask, and it was never anchored: `AskDrawer` renders on the shared `BottomSheet` at size `md`, a centred 540 px
native-dialog modal above 768 px and the full-width swipe sheet at or below it. The owner ruled
(`proceed-with-restated-scope`, escalation HEL-2032-1796922640253-4d160c): Refine uses exactly that presentation.

## Goals / Non-Goals

**Goals:** one fewer toolbar entry (no conversation button on the dashboard view, at any width or tier); Refine in
the ask's dialog/sheet with the ask's form, loading, error and result styling; the refine flow unchanged in
behaviour; conversations still reachable (desktop rail, phone navigation).

**Non-Goals:** a toolbar-anchored popover (owner ruling); the review page and apply/undo (`/patch-sets/review`,
`PatchSetReview`), `useRefinement`, `refinementService`, the refinement API; the ask; ⌘K and the command palette's
"Open assistant" action; the command bar's assistant button on non-dashboard routes.

## Decisions

### D1. Remove the conversation button from the dashboard toolbar, every tier (orchestrator call, owner-accepted)

- `DashboardMetaRow`: delete the `assistantButton` and the narrow-tier kebab "Open assistant" item, and the
  `onOpenQuickLauncher` prop and its `App.tsx` wiring for this component. Rationale: removing only the icon would
  move the same entry into the menu at narrow widths, which defeats "fewer entry points". The no-dashboard-selected
  case (today "the assistant button is still in the row") also loses it: the row is the dashboard view's toolbar.
- `CommandBar`: hide the assistant IconButton when `onDashboardView` (the phone dashboard view, the only place the
  command bar renders on a dashboard route). It stays on every other route, unchanged.
- ⌘J (the quick launcher) and ⌘K (the command palette, whose "Open assistant" action opens the same launcher), both
  in `GlobalCommandShortcuts`, and `QuickLauncherOverlay` stay. The owner's "keep ⌘K" means the palette; neither
  binding changes.
- Dead code after the removal (`MessagesSquare`, `shortcuts`/`formatCombo`/`isMacPlatform` imports and
  `quickLauncherLabel` in `DashboardMetaRow`) is deleted.
- The kebab ("Dashboard actions") must still render when it has items. For a viewer at the narrow tiers its only item
  used to be "Open assistant"; with it gone the menu has no items and is not rendered (the existing
  `kebabItems.length > 0` gate). That is correct: a viewer has nothing else to do there.
- Layout: the meta row's tier thresholds (`useMetaRowTier`) were measured with the assistant button present; with
  one fewer control the row only gets more room, so no threshold changes. The executor confirms one line at the
  spec's widths (1280 px window, context list 400 px, view and edit modes) in the running app.

### D2. Conversations stay reachable

- Desktop: the rail's assistant section and its context list (`AssistantContextList`) reach `/chat` and every
  conversation; unchanged. Proven in the running app and by an e2e assertion (navigate from a dashboard to a
  conversation via the rail with no toolbar button).
- Phone (390 px): there is no side rail. The phone path is the command bar's assistant button on non-dashboard routes
  (e.g. Home), which opens the same quick launcher with "Browse all conversations" to `/chat`. The executor proves a
  concrete path from the phone dashboard view to a conversation in the running app and in e2e. If no such path
  exists, that is a finding to raise before shipping, not to paper over.

### D3. Refine in the ask's presentation: `RefinementDialog` on `BottomSheet` size `md`

- Replace `RefinementChatDrawer` (component, CSS and test) with `RefinementDialog` in the same folder (rename, so the
  old drawer classes cannot linger): `<BottomSheet open title="Refine with AI" size="md" onClosed={onClose}
  className="refinement-dialog">`. `BottomSheet`/`Modal` provide the focus trap, focus restore to the opener,
  Escape, the backdrop and the close button, and the phone swipe sheet; the hand-rolled backdrop button, `<aside>`,
  X button, `createPortal` and the `useOverlay` registration are removed. Before removing `useOverlay`, the
  executor checks what it guarantees today (single active overlay: opening Refine closes another overlay) and
  whether `Modal` already gives the equivalent; any lost behaviour is kept, not dropped silently.
- `onClosed` runs after the exit animation; `App.tsx` flips `isRefinementOpen` false there (the ask's pattern).
  Focus restore: the opener is a kebab menu item that unmounts, so pass `restoreFocusSelector` for the
  "Dashboard actions" trigger exactly as `AskDrawer` does (shared helper or the same effect, not a second copy if a
  small shared hook is cleaner; the executor decides and states it).
- Same width as the ask: no feature CSS sets width; `size="md"` gives the 540 px dialog. Same anchoring: centred
  dialog above 768 px, the swipe sheet at or below.
- Body, in the ask's order (`AskPanel`: form, status region, result, error) and styling:
  - Description line (kept copy: "Describe a change to this dashboard. We'll draft a reviewable patch set — nothing
    changes until you accept it.") as muted small text, above the form.
  - Form: the ask's `FormField` + `Textarea` pattern. The visible label "Describe a change" IS the field's accessible
    name (no `aria-label` override; WCAG label-in-name); tests query by it. `submitOnEnter`, a hint line, and a
    right-aligned primary `ui-modal-btn ui-modal-btn--primary` submit ("Propose changes", "Send" for a follow-up)
    that shows the inline `Spinner` + "Composing your patch set…" while pending, replacing the drawer's separate
    progress row. The message is kept in the field while pending and after an error (the ask keeps its text); on a
    successful turn it is cleared (unchanged refinement behaviour).
  - Status: one `sr-only` `role="status"` live region ("Composing your patch set…" while pending, "Patch set ready."
    after a turn), the ask's pattern.
  - Result, BELOW the form (the ask's placement, AC2): the thread, oldest turn first (`MessageTurn` bubbles), then
    "Review & apply" as a secondary `ui-modal-btn` under the thread whenever a patch set exists and no turn is
    pending (visible in idle and error; hidden while pending, as today it is hidden outside idle). The thread is a
    record, the input above it is where the next turn starts, matching the ask's "question then answer" reading
    order rather than a chat log's input-at-bottom.
  - Error: `InlineError variant="banner"`, copy from the existing `errorCopyFor`, BELOW the result. Its `onRetry`
    re-sends the last submitted message (the ask's retry semantics, replacing the drawer's "Try again" that only
    returned to idle; the message is still in the field either way). `InvalidProposal` keeps its hint and gets no
    retry (re-sending the same text would fail the same way; the user edits and submits). `BudgetExceeded` shows
    "Start a new conversation" instead of retry (unchanged).
  - Reuse `ask.css` classes where the shape is identical (`ask-form`, `ask-form__field`, `ask-form__actions`);
    refinement-only classes (thread, description) live in a small `RefinementDialog.css` with tokens only.
    If importing `features/ask` CSS from `features/dashboards` is a layering problem, move the shared rules to a
    shared class rather than duplicating them; the executor states the choice.
- Behaviour kept exactly: the `target`/sessionStorage/rehydrate/dashboard-switch-reset logic, follow-up turns,
  never auto-navigating, "Review & apply" navigation and reset, "Start a new conversation". The executor moves this
  state logic into a hook (`useRefinementConversation`) if that keeps `RefinementDialog.tsx` well under ~400 lines;
  any new file must be under ~400 lines (fix-in-PR).
- `App.tsx` mounts `RefinementDialog` (with `open={isRefinementOpen}`) under the same `selectedDashboardId !== null`
  gate and keeps it mounted while closed, so the in-memory thread survives close and reopen as it does today.

### D3a. Files that cite the removed drawer

Updated in this PR, so nothing names a deleted component:
- `shared/chrome/MobileNavSheet.subtle.css.test.ts:25-29` reads `RefinementChatDrawer.css` and asserts its subtle
  backdrop keyframes: remove that case (the refine surface now uses `BottomSheet`, whose subtle-motion fade is
  `fadeSheet`, already covered by `BottomSheet`'s own tests; the executor names that test).
- `shared/chrome/shortcuts.ts:110` (`isOverlayOpen` doc) and `shortcuts.test.ts:162`: the refine surface is a native
  `dialog[open]`; reword, and keep the test asserting what it actually checks.
- `DESIGN.md` (lines ~201, ~484, ~1502, ~1753) cites `RefinementChatDrawer` as an example: replace each citation
  with a live example (the ask/refine `BottomSheet`, or another surface that still follows that rule), never drop
  the rule itself.
- `features/patchSets/README.md:9`; comments in `App.tsx`, `Spinner.tsx`, `QuickLauncherOverlay.tsx`,
  `ProposalHandoff.tsx`, `e2e/hel666-single-assistant-entry.spec.ts`.
- `hel666-single-assistant-entry.spec.ts` is quarantined (`playwright.config.ts` `testIgnore`): edited for
  correctness, never counted as gate evidence. The assertions this change relies on live in the new spec (D5).

### D4. Phone

The swipe sheet (`BottomSheet` at ≤ 768 px), the same as the panel ask sheet. On phone Refine is reached from the
command bar's "Dashboard actions" kebab (editor/owner). The executor checks it at 390 px: the textarea and buttons
fit, the submit button meets the 44 px touch floor (`hel813` rule), and the sheet's swipe/close dismisses it.

### D5. Tests

- Red first (C12): before implementation, commit failing tests: meta row has no "Open assistant" control at any tier
  (wide, icon-only, kebab tier, no dashboard selected); phone dashboard command bar has none while a non-dashboard
  route still does; Refine opens a `dialog` named "Refine with AI" inside the shared sheet (`.ui-modal`-based,
  `BottomSheet`) and no `.refinement-drawer` aside exists; the form/loading/error/result states as in D3.
- `RefinementChatDrawer.test.tsx` becomes `RefinementDialog.test.tsx`: every existing behavioural assertion (target,
  one rehydrate GET, dashboard switch reset, follow-up, Review & apply navigation + state, budget reset, error
  copy) is kept, with only container queries changed.
- Unit tests that name the assistant trigger (`DashboardMetaRow*.test.tsx`, `AppShell.dashboardMetaRow.test.tsx`,
  `CommandBar.test.tsx`, `App.shellCreate.test.tsx`) are updated to assert its absence on the dashboard view.
- e2e: update `hel666-single-assistant-entry`, `hel813-mobile-touch-target-floor`,
  `hel1773-viewer-grantee-dashboard-viewer-read-only` and `support/hel1583-glass-nav/menus.ts` where they drive or
  count the dashboard-view assistant button. Add one e2e spec (desktop and 390 px) that opens Refine from the kebab,
  fakes `POST /api/refinements` at the browser with a valid patch set, sees the result, activates "Review & apply",
  lands on `/patch-sets/review`, applies, and undoes (the review page's existing apply/undo, against the real
  backend with a keyless model). If apply against the real backend needs a real patch set for a lane-DB dashboard,
  build it from that dashboard's ids; never against the shared DB (C14).
- Visual: the running app, light and dark, at 1280 px and 390 px: Refine idle, loading, error, result; the toolbar
  without the conversation button; screenshots saved as evidence.

### D6. Specs

Delta specs: `refinement-chat-surface` (MODIFIED: the three requirements that say "drawer"/`RefinementChatDrawer`
reworded to the dialog, behaviour unchanged; ADDED: the presentation requirement), `dashboard-meta-row` (actions
requirement without the assistant trigger), `chat-quick-launcher` (the trigger is shown on every authenticated route
except `/chat` and the dashboard view; the dashboard-view scenario negated; ⌘J and the palette remain the
dashboard-view entries), `mobile-bottom-nav` (the header's "Open assistant" is on non-dashboard routes; the phone
path from a dashboard is Home, then "Open assistant", then "Browse all conversations").

## Risks

- `useOverlay` removal could change Escape/overlay interplay (e.g. the quick launcher and Refine both open). Mitigated
  by D3's check and a unit test that opening Refine while another overlay is active leaves one open surface.
- A phone user on a dashboard has one more tap to reach conversations (Home first). Intended by the ticket.
