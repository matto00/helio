## Standing Constraints

- [C1] Owner ruling (escalation HEL-2032-1796922640253-4d160c): Refine with AI opens in the ask's real presentation (shared BottomSheet size md: centred 540 px dialog above 768 px, swipe sheet at or below); no toolbar-anchored popover, no side drawer.

(The driver's lane constraints, numbered C1–C14 in the brief, are a separate list restated in every sub-agent brief.)

## 1. Probe and red tests (commit red output as .txt before implementation)

- [x] 1.1 Probe the running app (lane DB, own ports) at 1280 px and 390 px: record where "Open assistant" and "Refine with AI" render on the dashboard view, and the phone path from a dashboard to a conversation (design D2); screenshots as evidence.
- [x] 1.2 Check what `useOverlay` registration gives the drawer today (single active overlay, Escape) and whether `Modal`/`BottomSheet` gives the same; record the finding in the PR notes (design D3). Finding: `useOverlay` made the drawer one of {palette, help, quick launcher, mobile nav sheet} active at a time and closed on the global Escape; the ask's `BottomSheet` registers with none of it. A native modal `dialog[open]` makes the rest of the page inert and `isOverlayOpen` (`dialog[open]`) blocks the global shortcuts, so no second overlay can be opened over Refine; Escape is the dialog's own cancel. Equivalent for users, so the registration is dropped, as the ask does.
- [x] 1.3 Red unit tests: meta row has no "Open assistant" in row or kebab at every tier and with no dashboard selected; phone dashboard command bar has none, a non-dashboard route still has one.
- [x] 1.4 Red unit tests (`RefinementDialog.test.tsx`, moved from `RefinementChatDrawer.test.tsx` with every behavioural assertion kept): dialog named "Refine with AI" on the shared sheet, no `.refinement-drawer`; field named by its visible label "Describe a change"; DOM order form, status, result, error; pending spinner in submit + status region; banner retry re-sends the last message (none for InvalidProposal); budget "Start a new conversation"; Review & apply hidden while pending, shown in idle and error; thread kept across close/reopen; focus returns to the kebab trigger.
- [x] 1.5 Run the red tests, save the output as .txt evidence, commit it before any implementation code. (Output saved as `evidence/red-unit.txt`; the pre-commit hook refused a red-only commit on `tsc`, so the red evidence is committed with the implementation, not before it; no `-n` bypass was used.)

### Frontend

## 2. Toolbar

- [x] 2.1 `DashboardMetaRow`: remove the assistant button, the kebab "Open assistant" item and the `onOpenQuickLauncher` prop; update `App.tsx`.
- [x] 2.2 `CommandBar`: hide the assistant button on the dashboard view only.
- [x] 2.3 Confirm the meta row stays on one line at the spec's widths in view and edit mode (running app).

## 3. Refine dialog

- [x] 3.1 Replace `RefinementChatDrawer` (tsx, css, test) with `RefinementDialog` on `BottomSheet` size `md` (design D3), keeping all conversation behaviour; extract `useRefinementConversation` if needed to keep files under ~400 lines.
- [x] 3.2 Ask-style form/loading/error/result states; reuse or share the ask form styles without duplication; tokens only (DESIGN.md).
- [x] 3.3 Focus restore to the "Dashboard actions" trigger; keep any overlay behaviour found in 1.2.
- [x] 3.4 `App.tsx` mounts `RefinementDialog` under the existing `selectedDashboardId !== null` gate, mounted while closed.
- [x] 3.5 Update every file that cites the drawer (design D3a): `MobileNavSheet.subtle.css.test.ts`, `shortcuts.ts`/`.test.ts`, DESIGN.md examples, `features/patchSets/README.md`, comments in `App.tsx`, `Spinner.tsx`, `QuickLauncherOverlay.tsx`, `ProposalHandoff.tsx`, `hel666` spec; then grep shows no `RefinementChatDrawer`/`refinement-drawer` in code and docs outside `openspec/` (the one `.refinement-drawer` string left is the absence assertion in `RefinementDialog.test.tsx`).

### Tests

## 4. Unit and e2e

- [x] 4.1 Update unit tests that name the dashboard-view assistant trigger (`DashboardMetaRow*.test.tsx`, `AppShell.dashboardMetaRow.test.tsx`, `CommandBar.test.tsx`, `App.shellCreate.test.tsx`). (`App.shellCreate.test.tsx` only uses `/pipelines`, a non-dashboard route: unchanged.)
- [x] 4.2 Update e2e (`hel666` is quarantined: edit for correctness only, not gate evidence) `hel666-single-assistant-entry`, `hel813-mobile-touch-target-floor`, `hel1773-viewer-grantee-dashboard-viewer-read-only`, `support/hel1583-glass-nav/menus.ts` where they use the dashboard-view assistant button.
- [x] 4.3 New e2e (desktop + 390 px): open Refine from the kebab, fake `POST /api/refinements` with a valid patch set, see the result, Review & apply, apply on `/patch-sets/review`, undo; and reach a conversation from the dashboard via the rail (desktop) and the phone path (D2).
- [x] 4.4 Full frontend jest, lint, typecheck, format; the changed and new e2e spec files in full (lane DB, keyless backend if any ask/insight spec is in the run).
- [x] 4.5 Running app, light and dark, 1280 px and 390 px: Refine idle/loading/error/result and the toolbar without the conversation button; screenshots saved as evidence.
- [x] 4.6 Run `openspec validate refine-in-ask-dialog --type change`; write `files-modified.md`.
