# HEL-2032: Remove the dashboard conversation button; open "Refine with AI" as a popover

## Description

The dashboard toolbar has three ways to ask an agent something. The owner wants fewer entry points, and wants them to
behave the same way.

### What changes

* Remove the general conversation (speech bubbles) button from the dashboard toolbar. Conversations are already
  visible enough on the side rail.
* "Refine with AI" opens as a popover anchored to the toolbar, the way "Ask about this dashboard" does today, instead
  of a side panel.
* "Ask about this dashboard" moves into the panel menu, in a separate ticket.

## Acceptance criteria

- [ ] The dashboard toolbar has no general conversation button, and conversations stay reachable from the side rail.
- [ ] "Refine with AI" opens as a popover with the same look as the ask popover: the same anchoring, width, input,
  loading, error and result states. No side panel opens.
- [ ] The refine flow still works end to end: preview, apply and undo of a patch set. The existing refinement tests
  and e2e specs pass, updated where the container changed.
- [ ] Checked in light and dark, at desktop and phone widths.

## Owner ruling (escalation HEL-2032-1796922640253-4d160c, 2026-12-10, answered in chat)

`proceed-with-restated-scope`. The toolbar ask was removed by HEL-2031 and was never toolbar-anchored: it was
`AskDrawer` on the shared `BottomSheet` at size `md` (a centred 540 px dialog above 768 px, the swipe sheet at or
below it). "Refine with AI" opens in exactly that presentation, with the ask's input, loading, error and result
styling. The side drawer goes. AC2's "same anchoring and width as the ask" is read against that presentation.
The owner also accepted the orchestrator's call to remove the narrow-width "Open assistant" kebab item together with
the speech-bubbles button, keeping ⌘K.
