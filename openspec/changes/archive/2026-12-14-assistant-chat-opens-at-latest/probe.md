# HEL-2039 probe (task 1), measured on unmodified main

Setup: lane servers (dev 7471, backend 10378, DB helio_hel2039), a beta throwaway user, real conversations created via the API, `GET /api/assistant-conversations/:id` answered by a stub (about 43 turns plus a `propose_dashboard` tool_use/tool_result pair so `ProposalHandoff` renders). No converse call, no model call. Geometry read from the live layout (`getBoundingClientRect`, `elementFromPoint`).

## Container (candidate 4: container mismatch) -- NOT a cause
Ancestor chain from `.active-conversation-panel`: `.page-shell` (overflow visible) -> `.app-tabpanel` -> `main.app-content` (computed `overflow-y: auto`, the only scroller) -> app-body/app-shell/body/html (all visible, html scrollHeight == clientHeight). `.app-content` is the scroll container on `/chat` at 1280x800, 390x844 and 375x812.

## Plain open (candidate 1 timing, first open) -- lands at the bottom today
1280x800: scrollTop 4387, scrollHeight 5179, clientHeight 752 (true end 4427). Last message top 573..594, composer 694..751 (inside 48..800). Stable at 0, 300 and 1500 ms. 390x844: scrollTop 10359 vs true end 10399, Send button centre hit = the button. 375x812: same shape, hit = the button. The rest position is 40 px short of the true end (the page-shell bottom padding below the anchor) on every width.

## Equal-length switch (candidate 1 timing) -- CONFIRMED ROOT CAUSE
Two conversations A and B with the same number of turns, open `/chat` (lands at the bottom, as above), click the other in the sidebar, then back: after each switch `scrollTop` is 0, scrollHeight 5179, last message at top 4960 (below the fold), composer 5081..5138, `elementFromPoint` at the Send button centre returns null (off screen). The effect keys on `[effectiveId, transcriptLength]` and runs the moment `effectiveId` changes, while the panel is still showing the "Loading conversation" spinner (short page), so the scroll is a no-op; when the transcript renders the page grows, and because `transcriptLength` equals the previous conversation's it never re-runs. Only a `transcriptLength` change (0 -> N on a first open) happens to re-fire it after render. This is the confirmed cause of "opens at the top": the scroll is tied to the wrong moment (effectiveId change, not transcript rendered) and a length-only second trigger.

## Late growth (candidate 2) -- confirmed mechanism, no real late source found
There is no observer: any growth after the one-shot effect is not followed (the synthetic case below is red on main). Candidate real sources checked: `/api/assistant-models` answering late does not change height (`modelLabelFor` renders the model id before the catalog loads, same line), and `ProposalHandoff` renders in the same commit as the transcript. So the e2e uses a labelled synthetic growth inside the panel root (design D5).

## Rest target vs bottom nav (candidate 3, HEL-785) -- no longer reproduces on main
At 375x812 and 430x932 in light and dark the Send button's centre hit-test returns the button on current main (HEL-1605's `scroll-padding-bottom: var(--bottom-nav-height)` on `.app-content` is honoured by `scrollIntoView`). AC4 is already satisfied on main; the phone e2e cases are guards. The true-end target keeps it satisfied.

## New turn (AC3)
Held converse + scroll up to 1200 px + fulfil: `scrollTop` jumps by 3339 px to the bottom (the unconditional `transcriptLength` scroll interrupts a reader). A new turn while at the bottom follows into view (green on main).

## Conclusion
Matches the design (D1-D7); no contradiction. Root cause: the one-shot, `effectiveId`/`transcriptLength`-keyed `scrollIntoView` (fires before the transcript renders on a switch, never re-fires for equal length, no late-growth follow, unconditional on new turns). Candidates 3 and 4 are not causes today.

## Per-case red/green on main (spec: e2e/hel2039-chat-opens-at-latest.spec.ts, red-e2e.txt)
| case | main | label |
| --- | --- | --- |
| desktop open | green | GUARD (mutation: never scroll) |
| equal-length switch | RED | proof |
| late growth (synthetic) | RED | proof |
| new turn, scrolled up | RED | proof (real defect path, stubbed converse) |
| new turn, at bottom | green | GUARD (mutation: drop the follow-at-bottom scroll) |
| phone 375/430 x light/dark (4 cases) | green | GUARD (AC4 already holds on main via HEL-1605; would go red if the rest target ends under the nav) |
