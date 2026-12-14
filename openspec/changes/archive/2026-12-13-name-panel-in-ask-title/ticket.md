# HEL-2053: Name the panel in the ask drawer and sheet title

## Description

When you ask about a panel, the ask drawer (desktop) or sheet (phone) is titled "Ask about this panel". Once the
drawer's backdrop or the phone sheet covers the dashboard, the panel is no longer visible, so the reader can't tell
which panel "this" means.

## Acceptance criteria

- [ ] The ask drawer and sheet title identify the panel, for example "Ask about <panel title>". This ticket decides the
  exact wording and layout: a title or a subtitle, and how a long title is shortened.
- [ ] A panel with no title still gets a sensible label.
- [ ] Checked in the running app in both themes, at desktop width and at 390 px, following DESIGN.md.

## Agent notes

The title is set in `frontend/src/features/ask/ui/AskDrawer.tsx` (premise check: `AskPanel.tsx` sets no title), and the
panel-ask state is in `features/ask/usePanelAskState.ts`. Reviewers raised this as a non-blocking note on HEL-2031.
HEL-2055 (277464faf) recently fixed panel-ask close behaviour; it must not regress.

origin_kind: followup
origin_ticket: HEL-2031
