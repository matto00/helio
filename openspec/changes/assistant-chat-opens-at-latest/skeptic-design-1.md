## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD ac5ad0d1bd5c546188b194da60dcbf9ce9b51b4b (planning artifacts untracked in the change dir). No servers started; no model calls.

### What I verified (with evidence)
- Read ticket.md, proposal.md, design.md, tasks.md, specs/assistant-chat-nav/spec.md. No TODO/TBD placeholders; every AC has a spec scenario; scope is inside the ticket (no backend/schema change, correctly no contract delta).
- Live code `frontend/src/features/assistant/ui/ActiveConversationPanel.tsx:109-115`: one-shot `anchor.scrollIntoView({block:"end"})` on `[effectiveId, transcriptLength]`; anchor div after the composer at :284.
- Candidate 1 (timing) is supported by code reading: `assistantConversationsSlice.ts` `selectConversation.pending` sets `status = "loading"` but keeps the old `data`, so on a switch `transcriptLength` stays at the OLD conversation's length while the spinner shows; when the new data has the same length the effect never re-fires after the transcript renders. D2's keying on loaded `data.id` addresses this.
- Container: `.app-content` is `overflow-y: auto` (`App.layout.css:34-42`); the panel CSS adds no scroll region; the quick launcher renders the panel inside `Modal`, whose body is `overflow-y: auto` (`Modal.css:195`). D2's "nearest scrollable ancestor" is the right idea for both hosts.
- Candidate 3: `App.mobile.css:191-196` already sets `scroll-padding-bottom: var(--bottom-nav-height)` on `.app-content` at phone widths (HEL-1605), which `scrollIntoView` honours. design.md's candidate-3 text ("aligns the anchor to the scrollport's bottom edge, which on phones is behind the floating nav") does not mention it, so it may be stale. Not blocking: the probe (task 1) will measure it, and D2's true-end target does not depend on it.
- converse is stubbable without a model call: `hel2038-converse-cutoff-recovery.spec.ts:33` routes `**/api/assistant-conversations/*/converse`, and `converse.fulfilled` (slice ~:359) replaces `activeConversation.data` with the response. So a real new turn can be delivered in e2e with no Anthropic call.

### Verdict: REFUTE

The fix shape is plausible for AC1, AC2 and AC4. Two defects in the plan are cheap to fix now and expensive to find later.

### Change Requests
1. **D2 container resolution can bind the hook to the wrong scroller (regression for new or short conversations).** D2 resolves the container as the nearest ancestor with `overflow-y` auto/scroll *and actually scrollable*, falling back to `document.scrollingElement`, and does not say when that happens. If it runs at open time on content that does not overflow yet, it skips `.app-content` (or the Modal body) and picks the document scroller. Examples: a brand-new conversation, where `effectiveId` goes from null to the new id after the first send, or any short conversation. The app shell does not scroll the document, so later growth writes `scrollTop` on the wrong element, the scroll listener never sees the user's scrolls, and new turns are never followed. Today's `scrollIntoView` does handle this case, so it would be a regression. Revise D2 as follows:
   - Resolve by computed `overflow-y` (auto/scroll/overlay) only, not current overflow. Otherwise re-resolve on every write and every listener attach.
   - State when resolution happens.
   - Add a unit test with a mutation: a container that is not overflowing at open, then grows, must still be followed.
2. **AC3 has no test that is red against the actual defect path.** The current violation of AC3 is the unconditional scroll on `transcriptLength` in the panel. In the planned tests:
   - The D5 e2e only grows content synthetically (DOM append or a delayed dependency). That never changes `transcriptLength`, so the unpinned case would pass on current code.
   - The D4 unit tests run at hook level, so an implementation that kept the old panel effect next to the new hook would pass every planned test.

   Add an e2e case that delivers a real new turn through a stubbed converse route, with no model call. Hold the `converse` route, scroll the page up past `NEAR_BOTTOM_PX`, then fulfil it with the conversation plus one assistant turn, using the converse response shape the slice expects. Assert `.app-content` `scrollTop` is unchanged. Add the mirror case: stay at the bottom, fulfil, and assert the new last message and the composer are in view. Record the scrolled-up case red on current code in `red-e2e.txt`. Update tasks.md 2.1 to match.

### Non-blocking notes
- AC1 says "desktop and phone", but the phone e2e cases only assert the Send button's `elementFromPoint`. Also assert the last message's rect is inside `.app-content`'s visible rect at 375/430.
- AC2 names real late content (proposal card, markdown, images). Prefer a late-growth source the probe actually identifies over a DOM append into a React-owned tree. If a DOM append is used, append inside the observed panel root and say it is synthetic.
- In D4, tests that a do-nothing stub already passes ("does not move when unpinned", "disconnects on unmount") are guards. Label them as guards, with the mutation that turns each one red (red-vs-guard).
- design.md candidate 3 should mention the existing HEL-1605 `scroll-padding-bottom`, so the probe checks whether HEL-785's measurement predates it.
- The hook must be called above the panel's early returns (free tier, failed). Note that the failed early return renders a different root element, so the observer target changes there.
