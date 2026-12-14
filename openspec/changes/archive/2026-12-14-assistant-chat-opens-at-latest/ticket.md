# HEL-2039: Assistant conversations open at the top instead of the latest message

## Description

Opening a conversation starts at the top of the transcript. You have to scroll down to the bottom every time to see the latest message and the composer.

Absorbs HEL-785 ("Chat page auto-scroll rest position leaves the Send button under the mobile bottom nav"): at phone widths on `/chat`, the load-time auto-scroll rest position left the Send button 18.2 px underneath the floating bottom nav (`elementFromPoint` at the button's centre returned the nav). `scrollTop` at load was identical with either bar geometry, so the defect is in the auto-scroll target, not in `--bottom-nav-height` (which is shared with the toast viewport and content padding and is correct). Scrolled to the true end of the conversation there was zero overlap.

## Acceptance criteria

- [ ] Opening or switching to a conversation lands on the latest message with the composer visible, on desktop and phone.
- [ ] It still lands at the bottom when content below loads late (proposal cards, markdown, images).
- [ ] A new turn scrolls into view only when you're already near the bottom; reading older messages isn't interrupted.
- [ ] On phones, the Send button rests above the bottom nav, not under it (from HEL-785): `elementFromPoint` at the Send button's centre returns the button, verified at 375 px and 430 px in both themes from rendered geometry. The fix targets the auto-scroll rest position, not the bottom-nav clearance token.
- [ ] An e2e test opens a long conversation and checks the last message is in view.

## Agent notes

- `frontend/src/features/assistant/ui/ActiveConversationPanel.tsx` (~line 109) scrolls an anchor into view on `[effectiveId, transcriptLength]`, relying on `.app-content` as the scroll container. It isn't clear why that no longer lands at the bottom. Check whether the scroll container changed in the shell redesign, and whether content that renders after the effect grows the page.
- Cause not confirmed; investigate before fixing.
