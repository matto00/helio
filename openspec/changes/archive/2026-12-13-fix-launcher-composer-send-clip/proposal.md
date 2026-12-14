## Why

At 390 px the quick launcher (⌘J, `QuickLauncherOverlay`) cuts off its composer's Send button, so a phone user cannot
see or reliably tap the one control that sends a message. HEL-2032's final-gate skeptic found it; it predates HEL-2032.

## What Changes

- Fix the layout cause so the whole Send button sits inside the composer's visible area at phone widths (375, 390 and
  768 px) in both themes, with a 44 px touch target, using DESIGN.md tokens only.
- The composer is shared by the quick launcher and `/chat` (`ActiveConversationPanel` → `MessageComposer`): the fix
  lands where the cause is, and both surfaces keep their desktop layout.
- Add a fast e2e spec at 390 px (both themes) that is red on today's main and green with the fix.

## Capabilities

### New Capabilities

### Modified Capabilities

- `chat-message-composer`: adds a requirement that the composer's actions (model picker, Send) fit inside the composer's
  visible area at phone widths, with Send fully visible and tappable.

## Non-goals

- Redesigning the composer, the model picker or the quick launcher Modal.
- Other Modals' phone layouts (unless the measured cause is shared Modal CSS, in which case the fix must not regress
  them; see design.md).

## Impact

- `frontend/src/features/assistant/ui/MessageComposer.css` and/or `ModelPicker.css` (or the cause the executor measures).
- New e2e spec under `e2e/`; red-run evidence `.txt`.
