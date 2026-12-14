## Why

Opening an assistant conversation on `/chat` lands at the top of the transcript, so the user scrolls down every time to reach the latest message and the composer. On phones the load-time rest position also leaves the Send button under the floating bottom nav (HEL-785, absorbed). The existing one-shot `scrollIntoView` in `ActiveConversationPanel` does not reliably land at the bottom and its cause is not yet confirmed.

## What Changes

- Probe and record the confirmed root cause (in the running app, desktop and phone) before any fix.
- Replace the one-shot anchor scroll with a "stick to the latest message" behaviour: on opening or switching to a conversation, once its transcript has rendered, the page scroll container is brought to its true end (latest message and the composer in view) and kept there while content below grows late (proposal card, markdown, images), until the user scrolls away.
- A new turn scrolls into view only when the user is already near the bottom; reading older messages is not interrupted.
- On phones the rest position clears the bottom nav (the Send button is the element at its own centre), by targeting the scroll rest position, not `--bottom-nav-height`.
- A new e2e spec opens a long conversation (transcript served by a stubbed conversation read, no model call) and asserts the last message and composer are in view at desktop and phone sizes, including a late-growing case; red on current code first.

## Capabilities

### New Capabilities

### Modified Capabilities
- `assistant-chat-nav`: adds a requirement that the active conversation opens at, and follows, the latest message (with the near-bottom rule and the phone bottom-nav clearance).

## Impact

- `frontend/src/features/assistant/ui/ActiveConversationPanel.tsx` (replace the scroll effect), a new hook under `frontend/src/features/assistant/hooks/` with unit tests.
- Possibly `frontend/src/features/assistant/ui/MessageComposer.tsx` only if the probe shows it is involved; `assistantConversationsSlice.ts` is not expected to change (if it grows past ~400 lines it is split in this change).
- New e2e spec under `e2e/`. No backend, schema or API change.
