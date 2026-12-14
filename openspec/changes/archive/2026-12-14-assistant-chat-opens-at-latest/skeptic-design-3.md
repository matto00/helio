## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD ac5ad0d1bd5c546188b194da60dcbf9ce9b51b4b. The planning artifacts are untracked in the change dir. I started no servers, made no model calls and read no .env file. I read `lane-constraints.md` first and followed it.

### What I verified (with evidence)

**Round-2 CR1 (the pin rule can be unpinned by content growth): addressed.** D2 now unpins only when all three hold:
- `scrollTop < lastTop` (the page moved up);
- `scrollHeight >= lastHeight` (no shrink caused the move);
- the distance from the bottom is then greater than `NEAR_BOTTOM_PX`.

It re-pins when the distance is at or under the threshold. I traced the failure sequences against this rule:
- **Write, growth, then the scroll event.** The hook writes `H-C`, the content grows by more than 96 px, and the queued scroll event then reads `scrollTop == lastTop`. That is not "moved up", so the page stays pinned, and the ResizeObserver in the same rendering update follows to the new end.
- **Spinner collapse on a switch.** `selectConversation.pending` keeps the old `data` and shows the spinner, so `scrollTop` is clamped while `scrollHeight < lastHeight`. The page does not unpin, and the open effect re-pins it anyway.
- **Scroll anchoring.** When content above grows, scrollTop moves down, which never unpins. When it shrinks, `scrollHeight` shrinks with it, so the page does not unpin either.
- **Fractional scrollTop rounding after a write.** This can make `scrollTop` slightly lower than `lastTop`, but the distance condition (at or under the threshold) keeps the page pinned.
- **A genuine user scroll up.** The page unpins.
- **The AC3 e2e's programmatic `.app-content` scroll-up.** It also unpins. The rule does not depend on input events, which the e2e needs.

D4 adds the required red-first unit tests, each with its mutation: "growth between write and scroll event", and "shrink then regrow keeps pinned". It also adds the matching guard, "user scroll up unpins and growth does not move", labelled as a guard with its mutation. Tasks 2.2 and 2.3 match.

**Round-2 non-blocking notes: folded in.**
- Red or green on main is now recorded per case, and a green-on-main case is labelled a guard (D5, task 2.3).
- If AC4 is already fixed on main, that is recorded explicitly.
- Growth outside the observed root is named under Risks.
- The same-id reload behaviour is stated as a deliberate choice.

**Live code re-checked against the design.**
- `ActiveConversationPanel.tsx:109-115`: the one-shot `scrollIntoView` on `[effectiveId, transcriptLength]`.
- `:117-142`: the free-tier and failed early returns render different roots.
- `:148-150`: `isLoadingSelected` matches D2's open key, `status === "succeeded" && data.id === effectiveId`.
- `:280-285`: the root is a single, stable element across the empty, loading and loaded states, so the ResizeObserver target does not churn on switch. Only the two early returns change it, which D2's "re-attach when the root element changes" covers.
- `ChatPage.tsx:98-106` renders nothing after the panel.
- The only `overflow-y: auto` in the `/chat` ancestor chain is `.app-content` (`App.layout.css:38`). `ToolCallIndicator.css:69` is a descendant, not an ancestor. So computed-style resolution picks `.app-content` on `/chat` and the Modal body in the quick launcher.

**AC coverage.**
- **AC1:** open and equal-length switch. The switch case is red on main by code reading, because the effect does not re-fire after a same-length load.
- **AC2:** late growth while pinned, through the ResizeObserver.
- **AC3:** a held-then-fulfilled stubbed converse, scrolled up and at the bottom. It is red on main through the unconditional `transcriptLength` effect.
- **AC4:** 375 and 430 px, both themes, using `elementFromPoint`; it may be a guard if HEL-1605 already fixed it.
- **AC5:** the long-conversation e2e.

**Plan quality.** I found no placeholders and no contradictions between the proposal, design, tasks and spec, and no scope drift. Correctly, there is no contract delta: no API or schema change.

### Verdict: CONFIRM

### Non-blocking notes
- **Same-id reload vs. the open key.** D2 says a same-id reload does not force `pinned = true`. During that reload, though, `isLoadingSelected` goes true and then false. A layout effect keyed on `isLoadingSelected ? null : data.id` would see `id -> null -> id` and re-fire. To get the stated behaviour, track the last opened id in a ref and treat it as an open only when the id differs. Either outcome is AC-neutral, but the code should match what D2 says.
- **Stale `lastHeight` after observer-driven growth.** D2 updates `lastTop`/`lastHeight` on scroll evaluations and hook writes only. After a shrink that fires no scroll event (an unpinned reader, `scrollTop` not clamped), `lastHeight` is stale-high, so the user's first upward scroll event is not counted as an unpin; the next one is. Refreshing `lastHeight` in the ResizeObserver callback too closes the one-event lag.
- **Exact `scrollTop` equality in the AC3 scrolled-up e2e.** That assertion can be brittle under Chromium scroll anchoring if anything above the viewport re-lays out on fulfil. Turn keys are index-based (`${turnIndex}-${blockIndex}`), so existing nodes persist, but a 1 px tolerance or an "earlier message rect unchanged" check would be sturdier. Do not loosen it so far that the main-branch jump (a full transcript's height) would pass.
- **AC2 late-growth source.** A delayed `/api/assistant-models` response, which renders the per-answer model labels late, is a candidate for a real (non-synthetic) late-growth source the probe can confirm.
