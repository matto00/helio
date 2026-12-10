## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD fdca1a0760b196cebe39675f5ba0dfd663c4725a. The change dir is untracked, so there is no diff yet.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=feature/refine-popover-drop-conversation-button/hel-2032`.
- **Phone dashboard toolbar is `CommandBar`: TRUE.** `app/dashboardChrome.ts` defines `usesDashboardMetaRow = !isPhoneShell && isDashboardViewPath(pathname)`. `App.tsx:163-181` renders `DashboardMetaRow` there and `CommandBar` otherwise. `CommandBar.tsx:232-241` renders the "Open assistant" `MessagesSquare` button on every route except `/chat*`.
- **Meta row assistant entries: TRUE.** In `DashboardMetaRow.tsx`, the kebab item is at line 129, the button at 131-140, and the render gate `(!shareInKebab || !selectedDashboard) && assistantButton` at 229. Removing the item can leave `kebabItems` empty for a viewer, and the gate `kebabItems.length > 0` at 230 handles that (design D1 is correct).
- **Conversations stay reachable on phone: TRUE, but they are reachable only through the header button.** `BottomNav` has five tabs and no Assistant tab. The comment in `navDestinations.ts:70-73` says the phone reaches the Assistant through "the header's 'Open assistant' button". After this change the phone path is Home (or any non-dashboard route), then the command bar's "Open assistant", then "Browse all conversations". Design D2 states this path correctly.
- **⌘K vs the quick launcher:** `GlobalCommandShortcuts.tsx` maps Cmd/Ctrl+K to the command palette (which has the "Open assistant" action) and Cmd/Ctrl+J to the quick launcher.
- **The ask's presentation (C1): TRUE as described.** `AskDrawer.tsx` uses `BottomSheet size="md"` and the `restoreFocusSelector` effect. `AskPanel` renders the form, then the sr-only status region, then the answer, then the `InlineError variant="banner"` with `onRetry=retry` (which re-sends). `BottomSheet`'s `open`/`onClosed` contract matches design D3.
- **`useOverlay` risk:** it is a single-active-id context with a global Escape handler (`OverlayProvider.tsx`). It is also used by `QuickLauncherOverlay`, `CommandPalette`, `HelpOverlay` and `MobileNavSheet`. D3 and the Risks section call out the check, which is appropriate.
- **Apply/undo can be tested end to end: TRUE.** `patchSetService.ts` has `applyPatchSet` (`POST /api/patch-sets/apply`) and `undoPatchSet` (`/api/patch-sets/:id/undo`). `stampFingerprints.ts` stamps update/delete fingerprints from the review page's preview, so a faked refinement result that carries real lane-DB ids can be applied and undone against the real backend.
- **Tests that name the trigger or the drawer** (grep for `Open assistant|refinement-drawer|Refinement message|Refine with AI|RefinementChatDrawer|...`):
  - Unit tests: `App.shellCreate`, `AppShell.dashboardMetaRow`, `CommandBar`, `DashboardMetaRow{,.narrowWidth,.roles}`, `RefinementChatDrawer.test`. All are in the plan.
  - Plus `shared/chrome/MobileNavSheet.subtle.css.test.ts:25-29`, which reads `features/dashboards/ui/RefinementChatDrawer.css` directly and asserts its `refinement-drawer-backdrop-in` keyframes. **This is not in the plan** and breaks when the CSS is deleted.
  - Plus `shared/chrome/shortcuts.test.ts:162` (named for the drawer's shape).
  - e2e: `hel666`, `hel813`, `hel1773` and `support/hel1583-glass-nav/menus.ts` are all in the plan. `menus.ts` uses `openAt`, which defaults to `/dashboards` at 375 px, so both of its tests click the phone dashboard's "Open assistant" and must change. `hel666` is **quarantined** in `playwright.config.ts` `testIgnore`.
- **Contract/spec coverage:** I grepped `openspec/specs` for the trigger and found specs that this change contradicts and the plan does not touch (Change Requests 1 and 2).

### Verdict: REFUTE

The design direction is sound, and it follows C1 and the owner ruling. The artifacts have contract gaps and two internal contradictions that must be fixed before execution.

### Change Requests

1. **Missing spec delta: `chat-quick-launcher`.** `openspec/specs/chat-quick-launcher/spec.md:10-30` contains the requirement "The app command bar SHALL include a persistent icon-button trigger, visible on every authenticated route (on the rail-shell dashboard view ... the meta row SHALL carry the same trigger)". It also contains the scenario "The trigger on the rail-shell dashboard view → the dashboard meta row shows the quick-launcher trigger". This change removes exactly that trigger on the dashboard view, at both desktop and phone widths. Add a MODIFIED delta that:
   - exempts the dashboard view (both shells), as it already exempts `/chat`;
   - replaces the rail-shell dashboard scenario with its negation;
   - keeps the Cmd/Ctrl+J and palette paths as the dashboard-view entries.
2. **Missing spec delta: `mobile-bottom-nav`.** At lines 105-132 the spec says "The Assistant SHALL be reachable through the header's 'Open assistant' button" and has the scenario "Assistant reachable on every tier". After this change, the phone header has no such button on the dashboard view. Add a MODIFIED delta that states where the header button appears (every non-`/chat`, non-dashboard-view route). Its scenario should name the phone path from a dashboard (design D2) so the requirement stays true.
3. **The `refinement-chat-surface` delta contradicts design D6.** D6 says "the drawer wording becomes the dialog", but the delta has only `## ADDED`. The base spec still requires "`RefinementChatDrawer` SHALL send `target`..." (line 10-11) and uses "drawer" in the requirements at lines 18-25 and 33-38. After archive, the living spec would name a deleted component. Add MODIFIED blocks for those requirements that reword "drawer" and `RefinementChatDrawer` to the dialog and `RefinementDialog`, with behaviour unchanged.
4. **Result placement: the proposal contradicts the design.** `proposal.md` says the result comes "below the form", as the ask places it in `AskPanel`. Design D3 says "Thread ... above the form when non-empty: the result state". AC2 asks for the ask's result state, so this decides whether AC2 is met. Pick one and state it the same way in the proposal, the design and the new spec requirement. Thread above the input is defensible for a multi-turn chat, but say so and justify it against AC2.
5. **Retry semantics are ambiguous.** D3 says "`InlineError variant="banner"` with `onRetry` (the ask's)", where the ask's retry re-sends the request. It also says "behaviour kept exactly", and today's "Try again" (`handleReset`) only returns to idle with the text kept. A competent implementer could build either. State which one ships. Also state whether "Review & apply" stays visible while a turn is pending or in error: today it renders only in the `idle` phase.
6. **Impact and tasks omit files that name the removed drawer.** Add a task that updates each one in this PR:
   - `frontend/src/shared/chrome/MobileNavSheet.subtle.css.test.ts:25-29` reads `RefinementChatDrawer.css` and will fail. Delete or retarget the assertion, and state whether `BottomSheet`'s subtle-motion fade already covers it.
   - `frontend/src/shared/chrome/shortcuts.ts:110` (the `isOverlayOpen` doc) and `shortcuts.test.ts:162`: the refine surface becomes a native `dialog[open]`, so these describe the drawer wrongly.
   - `DESIGN.md:201, 484, 1502, 1753` cite `RefinementChatDrawer` as a reference example for backdrop, entrance and reduced-motion rules. DESIGN.md is the binding design standard and must not cite a deleted component.
   - `frontend/src/features/patchSets/README.md:9`.
   - The comments that name the drawer in `App.tsx` (226, 247, 260, 282), `Spinner.tsx:6,15`, `QuickLauncherOverlay.tsx:20,24`, `ProposalHandoff.tsx:18` and `e2e/hel666-single-assistant-entry.spec.ts:64`.

### Non-blocking notes

- The proposal's "The ⌘K quick launcher" is wrong. ⌘K is the command palette, which carries the "Open assistant" action. ⌘J opens the quick launcher (`GlobalCommandShortcuts.tsx`). The owner's "keeping ⌘K" reads correctly as the palette. Fix the wording so the executor does not "fix" a binding.
- `e2e/hel666-single-assistant-entry.spec.ts` is quarantined (`playwright.config.ts` testIgnore, HEL-960), so task 4.4's "changed e2e files in full" cannot run it. Its line 69 already asserts a "Refine this dashboard with AI" *button* that no longer exists. Edit it for correctness, but do not count it as gate evidence. Any assertion the plan relies on (desktop rail path to a conversation, dashboard view without the trigger) belongs in the new spec from task 4.3.
- D3 leaves open "aria-label 'Refinement message' only if tests require it". The tests are being rewritten anyway, so drop that option: the visible label "Describe a change" should be the accessible name (WCAG label-in-name).
- The snippet `<BottomSheet open title=...>` in D3 means `open={open}`. The component must stay mounted under the `selectedDashboardId` gate so the in-memory thread survives close and reopen, as it does today.
- After the button is removed, `DashboardMetaRow`'s `shortcuts`/`formatCombo`/`isMacPlatform`/`MessagesSquare` imports and `quickLauncherLabel` become dead. Lint will flag them.
