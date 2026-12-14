## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD ac5ad0d1bd5c546188b194da60dcbf9ce9b51b4b. The planning artifacts are untracked in the change dir. I started no servers and made no model calls. I read the lane constraints file and followed it.

### What I verified (with evidence)

**Round-1 change requests**
- **CR1 (container resolution): addressed.** D2 now resolves the container by computed `overflow-y` only. It states when resolution happens: in the open/switch layout effect, and again before every write, with the listener moved when the result changes. D4 adds the "not overflowing at open, then grows" unit test, with a mutation.
- **CR2 (AC3 real defect path): addressed.** D5 adds a held-then-fulfilled converse case, both scrolled up and at the bottom, and requires it red in `red-e2e.txt` (tasks 2.1 and 2.3).
- **Round-1 non-blocking notes: all folded in.** Phone cases now assert the last message's rect. The late-growth source is preferred over a synthetic append. Guards are labelled. HEL-1605's `scroll-padding-bottom` is noted under candidate 3. Hook placement above the early returns is stated.

**Is the AC3 e2e red on current code through the real path?** Verified from the code.
- `converse.pending` adds no optimistic turn and does not touch `activeConversation.status`: it only clears `lastTurnOutcome` and sets `converseInFlight` (`assistantConversationsSlice.ts:325-330`).
- `converse.fulfilled` replaces `data` wholesale (`:359-373`). `transcriptLength` therefore changes only on fulfil.
- The panel effect at `ActiveConversationPanel.tsx:111-115` then runs `scrollIntoView` unconditionally, so the scrolled-up case is red on main.
- After a successful converse the thunk does no refetch (`:165-167`). The stubbed GET cannot shrink the transcript mid-test.

**Equal-length switch.** `selectConversation.pending` keeps the old `data` and sets `status = "loading"` (`:292-293`). The panel then shows the spinner, and the page collapses. On a same-length switch the effect never re-fires after the transcript renders, so the D5 switch case is red on main. D2's key on the loaded `data.id` fixes this.

**ResizeObserver target actually resizes.**
- `.active-conversation-panel` is a flex column with no fixed height (`ActiveConversationPanel.css:1-10`). It sits inside `.page-shell`, a flex column with `min-height: 100%` (`PageShell.css:1-7`). The panel has no `flex-grow`, so its height follows its content and the observer fires on growth.
- `ChatPage.tsx:98-106` renders nothing after the panel, so late growth below the last message is inside the observed root.
- In the quick launcher, the container is `.ui-modal__body` (`Modal.css:187-198`, `overflow-y: auto`), and computed-style resolution reaches it.

**Phone rest target.** `.app-content` has `padding-bottom` and `scroll-padding-bottom: var(--bottom-nav-height)` at phone widths (`App.mobile.css:191-196`). The true-end target (`scrollHeight - clientHeight`) includes that padding, so the Send button rests above the nav without changing the token.

### Verdict: REFUTE

One design defect in the core mechanism remains. It undermines AC2, the late-growth case that is half of this ticket, and the planned tests would not catch it.

### Change Requests

1. **D2's pin rule can be unpinned by content growth rather than by the user, which breaks AC2.**

   **What D2 says.** Pinned state is recomputed on every `scroll` event as "distance from bottom <= `NEAR_BOTTOM_PX`". It also asserts that "scroll events caused by the hook's own writes leave it pinned because they land at the bottom". That assertion does not hold.

   **Why it fails.** A programmatic `scrollTop` write queues its `scroll` event for the next rendering update's scroll steps, and those steps run *before* ResizeObserver notifications. Take this sequence:
   1. The hook writes `scrollTop` to the end (on open, or on a follow).
   2. A React commit grows the panel by more than about 96 px before the next frame. Late content arrives from a task: the model labels once `assistantModels` resolves, a font swap reflow, or `ProposalHandoff` content.
   3. The pending scroll event's handler reads `scrollHeight`, which forces layout with the grown content. It sees a distance greater than the threshold and unpins.
   4. The ResizeObserver callback in that same update then declines to follow.

   The page stays short of the bottom, which is the exact symptom the ticket reports. A shrink has the same problem: during a same-id reload the spinner collapse clamps `scrollTop` and fires a scroll event. One path that does a same-id reload is `saveAssistantModelPreference.ts:58`, which re-dispatches `selectConversation` for the active id.

   **Required revision.** Pinned state must change only on a user-initiated move away from the bottom, never because content changed size between a write and its scroll event. The executor picks the mechanism and states it in D2. Options:
   - Unpin only when `scrollTop` moved *up* relative to the hook's last observed or written value while `scrollHeight` did not shrink.
   - Key unpinning on user scroll input (`wheel`, `touchmove`, scroll keys or scrollbar `pointerdown`) followed by a scroll event.

   The design must also state how a shrink-and-regrow keeps a pinned user pinned.

   **Required tests.** Add a red-first unit test to D4 and to tasks 2.2/4.1:
   - After a hook write, the fake container's `scrollHeight` grows by more than `NEAR_BOTTOM_PX`.
   - The `scroll` event is dispatched before the fake ResizeObserver callback.
   - The hook must still follow to the new end.
   - Mutation that turns it red: revert to the "distance-only on every scroll event" rule.

   Add a matching guard: a genuine user scroll up past the threshold still unpins, and later growth does not move the page.

### Non-blocking notes

- **Initial-open and phone cases may already be green on main.** Not every D5 case is guaranteed red on main.
  - The initial-open case may pass. The current effect does re-fire when `transcriptLength` goes from 0 to N, and Chromium scroll anchoring may hide growth above the viewport.
  - AC4 may already hold since HEL-1605.

  Tasks.md C1 already requires such cases to be labelled guards. Make task 2.3 also record red or green on main **per case**. If the probe shows a case's real defect path is not reproduced by the stubbed transcript, record it as a guard in `probe.md`. Do not count it as proof. If AC4 cannot be made red because it is already fixed on main, record that explicitly instead of escalating it as a C1 contradiction.
- **Growth outside the observed root.** Growth above the panel is not observed: the `InlineError` or `PageStatus` siblings in `ChatPage`. This is acceptable, but say so in Risks.
- **Same-id reloads.** After the model-preference same-id reload, the pinned/unpinned behaviour should be a documented choice, not an accident (see CR1's shrink case).
