## Context

`ActiveConversationPanel` (rendered by `/chat`'s `ChatPage` and by `QuickLauncherOverlay`) ends with a zero-height anchor `<div>` after `MessageComposer`, and a `useEffect` on `[effectiveId, transcriptLength]` calls `anchor.scrollIntoView({ block: "end" })`. The panel has no scroll region of its own; on `/chat` the scroll container is `.app-content` (`App.layout.css`, `overflow-y: auto`). On phone widths `.app-content` has `padding-bottom: var(--bottom-nav-height)` (`App.mobile.css`) and the bottom nav floats over it.

The ticket says the cause is not confirmed. Readable candidates (unverified):

1. **Timing.** On open the effect fires while the detail is still loading (spinner content); it re-fires when `transcriptLength` changes, but not when a switch lands on a conversation with the same length, nor when anything renders after that commit.
2. **Late growth.** Content that renders or resizes after the effect (fonts, `ProposalHandoff`, markdown, images, the model picker, HEL-2038's working status) grows the page below the old rest point.
3. **Rest target vs floating nav (HEL-785).** `scrollIntoView({block:"end"})` aligns the anchor to the scrollport's bottom edge, which on phones is behind the floating nav; `.app-content`'s own padding-bottom lies below the anchor. HEL-785 measured scrollTop at load as identical regardless of bar geometry, and zero overlap when scrolled to the true end. Note: `App.mobile.css:191-196` now also sets `scroll-padding-bottom: var(--bottom-nav-height)` on `.app-content` at phone widths (HEL-1605), which `scrollIntoView` honours; HEL-785's measurement (2026-08-21) may predate it. The probe checks whether this candidate still reproduces on current main; if not, it is recorded as no longer a cause, and the true-end target still keeps the Send button clear.
4. **Container mismatch.** Some ancestor between the panel and `.app-content` became the nearest scroll container after the shell redesign, or `.app-content` no longer scrolls on `/chat`.

## Goals / Non-Goals

**Goals:** the five acceptance criteria in `ticket.md`; a confirmed, recorded root cause; an e2e that is red on current code.

**Non-Goals:** changing `--bottom-nav-height` or `.app-content` padding (shared with the toast viewport and content padding, and correct); introducing a separate scroll region inside the panel (a layout redesign); any backend, schema or slice behaviour change; virtualising long transcripts.

## Decisions

### D1. Probe first, record evidence (systematic-debugging law)

Before writing the fix, the executor reproduces in the running app (own lane servers, own user, a long transcript served by a stubbed `GET /api/assistant-conversations/:id`, see D5) at 1280x800 and 390x844, and records for each candidate above: the actual nearest scroll container of the panel, `scrollTop/scrollHeight/clientHeight` at effect time and after settling, whether the effect ran with the transcript rendered, and the Send button's `elementFromPoint` on phone. Result goes in `probe.md` in the change dir. The fix below is the planned shape; if the probe contradicts a decision here, the executor reports it and the design is revised before implementing (not silently adapted).

### D2. A small `useStickToBottom` hook replaces the one-shot effect

New `frontend/src/features/assistant/hooks/useStickToBottom.ts`, used by `ActiveConversationPanel`:

- **Container:** the nearest ancestor of the panel root whose **computed** `overflow-y` is `auto`, `scroll` or `overlay`, chosen by style only, never by whether it currently overflows (a short or brand-new conversation does not overflow yet, and must still bind to `.app-content`, or the quick launcher's `Modal` body, `Modal.css:195`). Fallback when no such ancestor exists: `document.scrollingElement`. **When:** resolved in the open/switch layout effect (once the panel root is attached), and resolved again before every scroll write; the `scroll` listener is attached to the resolved container and moved if a later resolution returns a different element. This works for `.app-content` on `/chat` and for the quick launcher without hard-coding a selector.
- **Hook placement:** called unconditionally above the panel's early returns (hooks rule). It takes a ref to the panel root; in the free-tier and failed branches that root is a different element (or the ref is not attached to the observed node), and the hook does nothing while its ref is null and re-attaches its observer when the root element changes.
- **Rest target:** the container's true end, `scrollTop = scrollHeight - clientHeight`, not aligning an anchor to the scrollport edge. On phones this includes `.app-content`'s nav-height padding, so the composer rests above the nav (candidate 3) without touching the token.
- **Pinned state:** a ref, `true` on open/switch. It changes only on a user-initiated move, never because content changed size between a write and its `scroll` event (a programmatic write's scroll event is dispatched in the next frame's scroll steps, before ResizeObserver callbacks, so a distance-only rule would see grown content and wrongly unpin). Rule, evaluated on each `scroll` event of the container, with `lastTop` = the last `scrollTop` the hook wrote or observed and `lastHeight` = the `scrollHeight` at that time:
  - **Unpin** only when `scrollTop < lastTop` (moved up) while `scrollHeight >= lastHeight` (no shrink caused the move), and the distance from bottom is then > `NEAR_BOTTOM_PX` (about 96 px, a named constant).
  - **Re-pin** when the distance from bottom is <= `NEAR_BOTTOM_PX` (the user came back near the bottom).
  - **Otherwise unchanged**: content growth with `scrollTop` unchanged, or a shrink that clamps `scrollTop`, never unpins.
  - `lastTop`/`lastHeight` are updated after every evaluation and every hook write.
- **Shrink and regrow:** a shrink (for example the spinner collapse during a same-id reload, such as `saveAssistantModelPreference.ts:58` re-dispatching `selectConversation` for the active id) leaves `pinned` as it was; when content regrows, a pinned user is followed back to the end by the ResizeObserver. A same-id reload is not an open/switch (the loaded `data.id` is unchanged), so it does not force `pinned = true`: an unpinned reader stays where the browser leaves them. This is the chosen behaviour, not an accident.
- **Open/switch:** keyed on the loaded conversation's id (`data.id`, only once `status === "succeeded"` and `data.id === effectiveId`), not on `effectiveId` alone, so it fires after the transcript has rendered, including a switch between conversations of equal length (candidate 1). Runs in a layout effect so the first painted frame is already at the bottom.
- **Late growth:** a `ResizeObserver` on the panel root; on any size change, if pinned, scroll to the end again (candidate 2). The observer is disconnected on unmount and on switch. Where `ResizeObserver` is missing (jsdom), the hook degrades to the open/switch scroll only.
- **New turns:** handled by the same observer: a new turn grows the panel, and the page follows only when pinned. The old unconditional scroll on `transcriptLength` is removed (AC3). The user's own send happens from the composer at the bottom, so they are pinned and follow their own turn.
- **User intent:** a user scroll away from the bottom unpins; scrolling back near the bottom re-pins. No timers.

Rejected: CSS `scroll-padding-bottom` plus `scrollIntoView` (fixes the rest target only, not timing or late growth); `overflow-anchor` (no help on first open, Safari support); a fixed delay/retry loop (flaky, still misses late growth).

### D3. Where the hook lives and file length

`ActiveConversationPanel.tsx` is 287 lines; the hook goes in its own file under `features/assistant/hooks/` so the panel shrinks. `assistantConversationsSlice.ts` (392 lines) is not expected to change; any file this change creates or grows past ~400 lines is split in this change, behaviour-preserving.

### D4. Unit tests

Jest/jsdom cannot lay out, so unit tests drive the hook with a fake scroll container (stubbed `scrollHeight`/`clientHeight`/`scrollTop`, computed `overflow-y: auto`) and a fake `ResizeObserver`:

- Red-first tests (fail against a do-nothing stub): lands at the end on open; re-lands on a switch with equal transcript length; follows growth while pinned; re-pins when the user returns near the bottom; **a container that does not overflow at open, then grows, is still the one written to and followed** (mutation: resolve by current overflow instead of computed style); **growth between a write and its scroll event does not unpin**: after a hook write, the fake container's `scrollHeight` grows by more than `NEAR_BOTTOM_PX`, the `scroll` event is dispatched before the fake ResizeObserver callback, and the hook still follows to the new end (mutation: distance-only pin rule on every scroll event); **a shrink then regrow keeps a pinned user pinned** (red against the do-nothing hook only: a clamped shrink leaves the distance from the bottom at 0, so no distance-only mutation can turn it red; the growth-between-write-and-scroll-event case is the one that pins the unpin rule, as recorded in verification.md).
- Guards (a do-nothing stub already passes them, so each is labelled a guard in its test name or comment, with the mutation that turns it red recorded): a genuine user scroll up past the threshold unpins and later growth does not move the page (mutation: drop the pinned check / never unpin); disconnects the observer and listener on unmount (mutation: drop the cleanup).
- A panel-level test that the old unconditional scroll on `transcriptLength` is gone is covered by the e2e new-turn case in D5 (the real defect path), not by a hook-level test.

### D5. e2e: real layout, no model call

New spec `e2e/hel2039-chat-opens-at-latest.spec.ts`: a per-test user (request-budget rule), a real conversation created via the API, and its `GET /api/assistant-conversations/:id` read fulfilled by a stub with a long transcript (about 40 turns, plain text, plus a `propose_*` tool_use/tool_result pair so `ProposalHandoff` renders), like `hel2038-converse-cutoff-recovery.spec.ts`. No converse call is made. Cases:

- 1280x800: open `/chat` on the long conversation; the last message's and composer's rects are inside `.app-content`'s visible rect.
- Switch to a second long conversation with the same turn count; same assertion.
- Late growth: after landing, grow content below the last message and assert the page follows while pinned. Prefer a real late-loading element the probe identifies (for example a stubbed response the proposal card depends on, delayed). If the test instead appends height, it appends inside the observed panel root and the test says it is synthetic.
- **New turn, scrolled up (AC3, the real defect path):** hold the `**/api/assistant-conversations/*/converse` route with `page.route` (as `hel2038-converse-cutoff-recovery.spec.ts:33` does; no model call), send a message from the composer, scroll `.app-content` up past `NEAR_BOTTOM_PX`, then fulfil the route with the converse response shape the slice expects (the conversation plus one assistant turn; `converse.fulfilled` replaces `activeConversation.data`). Assert `.app-content` `scrollTop` is unchanged. This case must be red on current code (the unconditional `transcriptLength` scroll).
- **New turn, at the bottom (mirror):** same, without scrolling up; assert the new last message and the composer are in view.
- 375x812 and 430x932, light and dark: the last message's rect is inside `.app-content`'s visible rect, and `elementFromPoint` at the Send button's centre is the button (or inside it).

The spec is run red on the pre-fix code and that run committed as `red-e2e.txt` before implementation (C12); it must include the scrolled-up new-turn case failing. The red/green outcome on main is recorded **per case**. A case that is green on main (for example the initial open, which the current effect may already handle when `transcriptLength` goes from 0 to N, or the phone Send-button case, which HEL-1605's `scroll-padding-bottom` may already fix) is labelled a guard in the spec and in `probe.md`, with what would make it red, and is not counted as proof; if AC4 is already fixed on main, record that explicitly (it is not a C1 contradiction to escalate). Keep the spec fast (shard-weight median).

### D6. Visual check

The evaluator/skeptic measure in the running app, both themes, desktop and phone, from rendered geometry.

### D7. Implementation notes (design gate round 3, non-blocking)

- The open/switch trigger tracks the last opened conversation id in a ref and fires only when the loaded id differs from it, so a same-id reload (`id -> loading -> id`) does not re-pin, matching D2.
- `lastHeight` is also refreshed in the ResizeObserver callback, so an unpinned reader's first upward scroll after a silent shrink is counted.
- The AC3 scrolled-up e2e compares `scrollTop` with a small tolerance (a few px) or checks an earlier message's rect is unchanged, kept far tighter than the main-branch jump (a transcript's height).
- A delayed `/api/assistant-models` response (per-answer model labels render late) is a candidate real late-growth source for the AC2 e2e; the probe confirms or rejects it.

## Risks / Trade-offs

- A `ResizeObserver` callback that writes `scrollTop` could loop if scrolling resized the panel; it does not (scrolling changes no panel size), and the write is a no-op when already at the end.
- Very tall transcripts: the hook does constant work per resize; no virtualisation in scope.
- Growth outside the observed panel root (`ChatPage`'s `InlineError`/`PageStatus` siblings above the panel) is not observed; acceptable, since it sits above the transcript and does not push the latest message down out of a pinned view by more than that sibling's height, and the next panel growth re-follows.
- The quick launcher may render the panel in a container that does not scroll; then the hook falls back to the document scroller, which is acceptable (no regression vs today).
