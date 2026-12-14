## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `b7ce6d6cb21a8f633a299f330c62a6a674f8e5ed` (commits 8fd4b2794 red-first, b7ce6d6cb implementation) against the live-resolved base `ac5ad0d1bd5c546188b194da60dcbf9ce9b51b4b` (origin/main).

### Phase 1: Spec Review — PASS
- AC1 (open/switch lands on latest, desktop and phone): met. `useStickToBottom` keys on the loaded id (`status === "succeeded" && data.id === effectiveId`), so it fires after the transcript renders, including an equal-length switch. The e2e equal-length switch case is red on main (probe.md, red-e2e.txt) and green now. I measured the same in the running app (Phase 3).
- AC2 (late content): met through a ResizeObserver on the panel root. The e2e growth is synthetic and says so in its title, which design D5 allows. I checked the executor's claim that nothing on this page grows late: `MessageTurn` renders plain text (no markdown and no `<img>`), `StreamingText` has no non-test importer, and `ProposalHandoff` renders in the same commit as the transcript. The claim holds.
- AC3 (a new turn follows only when near the bottom): met. The scrolled-up case goes through a held and then fulfilled stubbed converse round trip. It is red on main (a 3339 px jump) and green now, with a never-unpin mutation recorded as turning it red. This satisfies C1's "real defect path" clause.
- AC4 (phone Send button clear of the bottom nav, 375/430, both themes): met. Main already passed this (HEL-1605 `scroll-padding-bottom`), so those 4 e2e cases are labelled GUARD, as D5 requires. I confirmed the fixed rest position independently (Phase 3).
- AC5 (e2e long conversation, last message in view): met (`e2e/hel2039-chat-opens-at-latest.spec.ts`).
- C1 (workflow-state CONSTRAINTS): honoured. The behaviour ACs that main fails have red-first proofs. Every green-on-main case is labelled GUARD with its mutation, in the e2e titles, the unit test names and probe.md.
- Tasks: all marked done, and they match the diff. The spec delta `specs/assistant-chat-nav/spec.md` matches the behaviour. There is no scope creep and no backend, schema or slice change.

Issues: none blocking (see the suggestions on design.md D4 wording).

### Phase 2: Code Review — PASS
Gates, run fresh by me in WORKTREE_PATH (CLEAN_WORKTREE not set):
- `npm run lint`: exit 0
- `npm run format:check`: "All matched files use Prettier code style!"
- `npm --prefix frontend run typecheck`: exit 0
- `npm --prefix frontend run build`: exit 0
- `npm test` (3 workers, nice 19, lane DATABASE_URL): root 134/134 suites and 1377 tests passed; frontend 1215/1215 suites and 12309 tests passed
- e2e on the lane servers (2 workers, `--retries=0`): `hel2039-chat-opens-at-latest.spec.ts` 9/9 and `hel2038-converse-cutoff-recovery.spec.ts` 3/3 passed; the teardown deleted 12 users

Review:
- File sizes: hook 131 lines, test 198, e2e spec 203, support 178, and `ActiveConversationPanel.tsx` shrank to 285. All are under the ~400 limit.
- Type safety: no `any`. The one cast (`document.scrollingElement as HTMLElement | null`) is narrow.
- Hooks rule: the hook is called unconditionally above the early returns. A root swap (failed branch) detaches and re-attaches. The unmount cleanup disconnects the observer and removes the listener.
- Pin rule: unpins only on an upward move without a shrink beyond `NEAR_BOTTOM_PX`, a named constant. A same-id reload neither re-pins nor scrolls. This matches D2 and D7.
- No dead code: the anchor div and the old effect are gone, and no `scrollIntoView` mock is left in the assistant/app tests.
- Comments: the ticket-prefixed comments state the decision inline, as CONTRIBUTING requires.

Issues: none blocking.

### Phase 3: UI Review — PASS
Servers came up through `start-servers.sh` with the lane DB (`assert-phase servers` PASS) and were stopped through `stop-servers.sh` (STOPPED 7471,10378).

I measured in my own headless Playwright run, not the shared MCP browser (it was not used), against `http://localhost:7471`. I used one throwaway beta user per case, two real conversations of equal length (43 turns plus a `propose_dashboard` pair) with stubbed reads, and an aborting converse route. 0 converse requests were made. All 24 measurements below come from rendered geometry (`getBoundingClientRect`, `elementFromPoint`, `scrollHeight - clientHeight - scrollTop`). Raw data: `/home/matt/Development/helio/.concertino/scratch/HEL-2039/eval1/steps.ndjson`, with 24 screenshots beside it.

| width | theme | step | distance from end | last message in view | composer in view | Send centre hit |
| --- | --- | --- | --- | --- | --- | --- |
| 1280x800 | light, dark | open / switch to A / switch back to B (equal length) | 0 / 0 / 0 | yes | yes | button |
| 375x812 | light, dark | open / switch A / switch B (header switcher) | 0 / 0 / 0 | yes | yes | button (Send 659..703, nav top 744) |
| 430x932 | light, dark | open / switch A / switch B | 0 / 0 / 0 | yes | yes | button (Send 779..823, nav top 864) |
| 1280 / 375 / 430 | light, dark | quick launcher (Home, "Open assistant") | 0 (binds to `.ui-modal__body`) | yes | yes | button |

- `data-theme` was confirmed as light or dark on each measurement.
- Console errors: none in any flow.
- The panel's 1100 and 768 px layouts were not separately measured. The diff changes no CSS (the removed anchor div had zero height), so the panel's layout at those breakpoints cannot change.
- Accessibility: unchanged. No new interactive elements; the transcript keeps `role="log"`.

Issues: none.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- `e2e/support/hel2039-chat-latest.ts`, the JSDoc on `inView` (last lines of the file): it says "`bottomInset` removes a floating bar", but the function has no `bottomInset` parameter. Delete that clause, or add the inset so the phone assertion also excludes the bottom nav. The phone cases are covered today by the Send hit-test, and my measurement confirms the composer clears the nav.
- `design.md` D4 still says the shrink-then-regrow test's mutation is "unpin on any scroll event with distance > threshold". verification.md correctly records that this mutation cannot turn the test red: a clamped shrink leaves distance 0, and the growth-between-write-and-scroll-event case pins that rule. The test's own comment names the right mutation (drop the pinned follow). Align the D4 line so the planning artifact matches.
- `red-e2e.txt` is a condensed summary of the red run, not the runner's raw output. It is sufficient here because the failing assertions and values are quoted, but raw output is stronger evidence for C12.
