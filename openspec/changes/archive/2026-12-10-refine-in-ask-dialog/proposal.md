## Why

The dashboard toolbar offers too many ways to ask an agent something, and they behave differently. The owner wants
fewer entry points that look the same: drop the general conversation button (conversations are on the side rail), and
have "Refine with AI" open the way the ask does instead of a side drawer (HEL-2032; the ask itself moved into the
panel menu in HEL-2031).

## What Changes

- Remove the speech-bubbles "Open assistant" button from the dashboard view's toolbar: the desktop meta row (every
  width tier, including the "Open assistant" item of its narrow-tier "Dashboard actions" menu) and the phone
  dashboard view's command bar. Kept: the quick launcher (⌘J), the command palette (⌘K) and its "Open assistant"
  action, and the command bar's button on every non-dashboard route.
- "Refine with AI" opens in the ask's presentation: the shared bottom sheet at size `md` (a centred 540 px dialog
  above 768 px, the swipe sheet at or below it), titled "Refine with AI", in the ask's order: the labelled field and
  primary submit (spinner inside it while pending), then a status live region, then the result (the conversation
  thread, oldest first, with "Review & apply"), then a banner error whose retry re-sends the last message. The side
  drawer is removed.
- The refinement behaviour is otherwise unchanged: target = the open dashboard, the per-dashboard conversation in
  `sessionStorage`, follow-up turns, "Review & apply" to `/patch-sets/review`, "Start a new conversation" on budget
  exhaustion; nothing is written before the review page's accept.
- Docs and comments that cite the removed drawer (DESIGN.md examples, READMEs, code comments) are updated.

## Capabilities

### New Capabilities

### Modified Capabilities

- `refinement-chat-surface`: the surface is the ask-style dialog/sheet, not a drawer.
- `dashboard-meta-row`: the meta row no longer carries the assistant quick-launcher trigger.
- `chat-quick-launcher`: the command-bar trigger is not shown on the dashboard view (either shell).
- `mobile-bottom-nav`: the phone header's "Open assistant" is on non-dashboard routes; the path from a dashboard is
  named.

## Non-goals

- The `/patch-sets/review` page, the refinement API, `useRefinement` and patch-set apply/undo.
- The ask itself, the quick launcher overlay, ⌘J, ⌘K and the command palette.
- A toolbar-anchored popover (owner ruling on escalation HEL-2032-1796922640253-4d160c: use the ask's real
  presentation).

## Impact

Frontend only: `DashboardMetaRow.tsx`, `CommandBar.tsx`, `App.tsx`, `RefinementChatDrawer.tsx/.css` (replaced by
`RefinementDialog`), their unit tests, `MobileNavSheet.subtle.css.test.ts`, `shortcuts.ts`/`.test.ts`, the e2e specs
that use the dashboard-view assistant button, DESIGN.md and two READMEs/comments that cite the drawer. No API change.
