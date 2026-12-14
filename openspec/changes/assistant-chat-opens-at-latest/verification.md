# HEL-2039 verification (executor, cycle 1)

## Unit (frontend/src/features/assistant/hooks/useStickToBottom.test.ts)
Red on the do-nothing stub: 7 failed / 3 passed (red-jest.txt). Green on the implementation: 10 passed.
Mutations run on the implementation (each file edit reverted afterwards):
- unpin on any scroll event with distance > threshold (drop the "scrollTop moved up while content did not shrink" check): the growth-between-write-and-scroll-event case goes red.
- never unpin: "GUARD: a reader who scrolled up ..." and "re-pins ..." go red.
- resolve the container by "currently overflows": "binds to a container that does not overflow at open" goes red (the listener is not on that container at open).
- drop the unmount cleanup: "GUARD: disconnects the observer ..." goes red.
Note: the shrink-then-regrow case is red on the do-nothing hook (follow proof); a clamped shrink always leaves distance 0, so a distance-only mutation cannot be told apart there. It is the growth-between-write-and-scroll-event case that pins that rule.

## e2e (e2e/hel2039-chat-opens-at-latest.spec.ts, lane servers 7471/10378)
Main (red-e2e.txt): 3 red (equal-length switch, late growth, new turn scrolled up), 6 guards green. Fixed code: 9 passed. HEL-2038 spec still 3 passed. hel665/hel666 specs are quarantined in playwright.config.ts (HEL-951) and cannot run.
Mutations on the implementation (reverted): never unpin -> "new turn does not move a reader who scrolled up" red (Received 3371 px jump); observer follow disabled -> "late growth" and the GUARD "new turn at the bottom" both red.

## Rendered geometry (assertions in the spec, from live layout)
Desktop 1280x800: last message and composer rects inside `.app-content`'s rect after open, after an equal-length switch, after late growth and after a new turn at the bottom. Phone 375x812 and 430x932, light and dark (data-theme asserted): last message and composer inside `.app-content`, and `document.elementFromPoint` at the Send button's centre is the button (AC4; already true on main via HEL-1605, kept true by the true-end target).

## Gates
jest `src/features/assistant src/app`: 59 suites, 506 tests passed; full suite ran in the pre-commit hook. `npm run lint`, `npm run format:check`, `npm --prefix frontend run typecheck`, `npm --prefix frontend run build`: clean.

## Cycle 2 (final-gate skeptic, C1 labelling)
- Phone width cases (4) are now titled GUARD (green on main). Mutation run once on the fixed code (reverted): `.app-content { padding-bottom: 0 }` in App.mobile.css; "GUARD phone 375 light" goes red with `element at the Send button centre: NAV.bottom-nav` (the HEL-785 symptom). Note: a rest target that stops short of the true end does NOT turn it red (the button then sits higher, clear of the nav), so that is not the mutation.
- New case "phone 375: switching to a second conversation with the same turn count" (switch via the Switch assistant sheet): RED on main (the pre-fix ActiveConversationPanel.tsx from ac5ad0d1b, run once and restored), green on the fix. It is a proof case, not a guard.
- Unit "GUARD: does nothing while no conversation is loaded (null key)": mutation "scroll to the end on attach regardless of key" turns it red (dropping the `openKey !== null` check does not; it needs the attach-time scroll). Run once, reverted.
- New unit "GUARD: a same-id reload (a, null, a) neither re-pins nor scrolls an unpinned reader" (D7): passes on the do-nothing hook; mutation "re-pin on every key change" (drop the `openedKey !== openKey` check) turns it red. Run once, reverted.
