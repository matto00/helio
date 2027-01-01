## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: 486d6721c3235413d534eeadf548a70e64457a4b, against base 000886961 (`origin/main`, resolved live; `main` has nothing newer).

### Phase 1: Spec Review — PASS

Issues: none that block. Every `Done when` point is implemented and was seen working in the running app or is held by a test.
Spec deltas validate with `--strict`. No constraint is listed in `workflow-state.md`. The keyboard point has the two gaps in Phase 3.

Seen live in the lane:

| Claim | Result |
| --- | --- |
| A new alert is announced once with two tabs open | Both tabs claimed. One got `count 1`, the other `count 0`. |
| An alert that fired just before a reload | Announced after the first reload, nothing after the second. |
| Sign-in on a reloaded sign-in page, alert fired seconds before | First reads carry no `since`, the next asks from the plain `asOf`. No message, count 2. |
| Run started with the page's own button | Message after 1.4 s. |
| Run started elsewhere, no run stream open | Message after 28 s, inside the accepted 30 s. |
| Reading and dismissing | The alert events stayed `firing`. |

### Phase 2: Code Review — FAIL

Gates, called by me through `run-gate.sh`: lint, format, test and build answered from the stored passes (1,453 root and 14,818
frontend tests, exit 0). I did not start `backend-test`. I read its stored log (`backend-test-1798812528524-4083045.log`,
commit 44eb5058a, 17,492 passed, 0 failed, 27 canceled, exit 0), and `run-gate.sh --status` calls it reusable on this code.

Issue: one [mechanical] DESIGN.md rule is broken (change request 1).

Checked and sound: the rule lock with its bounded wait, the entry in the event's own transaction, forced RLS plus an explicit
owner filter, the claim statement and the lock order, input limits, `AlertDeliveryDispatcher`, the session reset, file sizes
(largest touched file 398 lines), no new dependency.

**Tests that were never shown red.** I read each one. All can fail:

- "list the owner's entries newest first and count them": asserts exact order, fields, counts before and after read and dismiss,
  and the event row. A wrong `ORDER BY`, a missing `dismissed_at` filter or a write to the event breaks it.
- "hand each alert to one caller only": the second claim must be 0 and `unannounced` 0. Without the `announced_at` write it answers 1.
- The 401 monitor test: asserts the exact list `["auth/clearAuth"]`. It is empty if the read does not go through the shared
  `httpClient` or is not sent at all.
- The list and POST tests in `alertsService.test.ts`: assert exact paths, bodies and the unchanged cursor.

### Phase 3: UI Review — FAIL

**Browser tests: 100 passed, 0 failed, no flake, no rerun** (2 workers, lane database). Logs, whole, in
`/home/matt/Development/helio/.concertino/scratch/HEL-517/eval1/`:

| Log | Files run | Result |
| --- | --- | --- |
| `browser-1.txt` | hel1578-home-changed-dot, hel1583-glass-nav-light (uses `menus.ts`), hel1585 guard-preconditions, auth-cookie-migration, hel1574 rail-and-list | 41 passed |
| `browser-2.txt` | hel1631 burst-discard-save, hel1632 baseline-burst-and-stale, hel1684 desktop, hel1733 desktop, hel1774-modal-scroll-shell | 31 passed |
| `browser-3.txt` | hel813-mobile-touch-target-floor | 28 passed |

Modal scroll budget: 75 requests plus 14 background reads, worst window 89 of the allowed 110.

Issues:

1. The rule-name link on the phone has an 18 px touch area (change request 1).
2. Keyboard focus is taken away or lost in two cases (change request 2).

**The missing title on the phone.** Same rule as Connectors, not as Settings. Sources, Pipelines and Connectors draw no in-page
title by DESIGN.md (the shell's hidden `h1` names the page, and it does say "Alerts"). Settings keeps a visible title. But
Connectors still shows its name on the phone in the "Sources | Connectors" row, and Sources in the header. With entries in the
list, Alerts shows its name nowhere on the phone. This follows the letter of the pattern; whether it is good enough is for the
skeptic and the morning list.

Other looks: both themes at 1280 and 390 px, and dark at 1100, 820, 768 and 320 px. No sideways overflow. Loading, empty and
error states work, Retry loads the list, and a failed dismiss puts the row back with an error message. No console error from the
alert flows; the pipeline page logs one 404, which matches the documented "no schedule" answer (not traced further), and my own
fast page opening hit the 429 limit. Because of that, dark 1280 Connectors, Settings and Sources did not load for me; I compared
dark Settings at 1280 with the executor's screenshot instead. Screenshots: `eval1/screens/`.

### Overall: FAIL

### Change Requests

1. **44 px touch area for the rule-name link.** `frontend/src/features/alerts/ui/AlertsPage.css:103` (`.alert-row__name--link`).
   DESIGN.md §3, "The 44px touch floor" [mechanical]: every control reachable by touch clears 44x44 px. Measured with
   `elementFromPoint` at 390 px (`eval1/eval3.txt`): the link is 18 px high and its touch area is 18 px; a short name ("Raced") is
   43 px wide. The page's buttons all measure 44. Add `position: relative` and a sized `::after` under the same
   `@media (max-width: 768px), (pointer: coarse)` block the buttons use, at least 44 px high and at least 44 px wide, and not
   smaller than a wrapped name. Guard it with `expectTapExpander()` from `shared/ui/tapTargetTestUtils.ts` (jest, no browser test).

2. **Focus on the Alerts page.** `frontend/src/features/alerts/ui/AlertsPage.tsx`. Reproduced in `eval1/eval2.txt`:
   - **Stolen focus.** `handleReadAll` sets `focusNext.current = ""`, and only the layout effect on `[items]` clears it. When the
     unread entries are only on older pages not yet loaded, marking all changes no shown item, so the effect does not run. Focus
     falls to `body` when the button goes, and the next time the list changes (a new alert, up to minutes later) focus jumps from
     wherever the user is to the page region. Seen: focus on "Show older" moved to the region when an alert fired. Make the move
     happen when the button goes, and never leave the request pending for an unrelated change.
   - **Lost focus.** "Show older" disappears after the last page and focus falls to `body`. Send it to a place in the list (for
     example the first newly added row's Dismiss) or to the region.

   Add a jest case for each, shown red first: (a) all shown rows read, `unread` above 0, press "Mark all as read", expect the
   region focused, then move focus, change the list from outside, expect focus unchanged; (b) press "Show older" on the last page,
   expect focus not on `body`.

### Non-blocking Suggestions

- On the phone, when Me is the current tab, the count covers the top right of the icon and touches the word "Me"
  (`390-dark-alerts.png`, `320-dark-alerts.png`). Skeptic's call.
- After "Mark as read" the focus moves to the same row's "Dismiss", so a second Enter dismisses the alert.
- The open page reads its list again only when the count changes. If one alert is read elsewhere and another fires between two
  checks, the count is equal and the list stays old until the next change. Same for an alert that resolves while the page is open.
- Retry also drops focus to `body` after a successful load. It uses the shared `InlineError`, so a fix belongs there.
