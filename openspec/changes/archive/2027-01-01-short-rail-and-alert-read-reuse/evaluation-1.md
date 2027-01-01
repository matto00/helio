## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed `f3e54815e1a6fa0d231725608811ae4ffdefc7b4` against base `5de2b00ecc29f5a4c54bc933d0b1fff74cb75180`.
Own live probe: `eval1/probe.txt`, `eval1/sheet.png`, `eval1/phone.png` in the run's scratch folder (also persisted).

### Phase 1: Spec Review — PASS

Issues: none.

- Every `Done when` line is met except the nightly run, which is task 2.5 at Delivery by plan and still has to be green.
- The four D1/D2 states and the D3 to D6 decisions are in the code as written. C1, C2, C3 hold.
- The logo is hidden only with "Expand list" shown at 440 px or less. The source of that ruling is the owner's answer
  relayed by the driver (`OWNER_ANSWERS`); the escalation is still open in the log on purpose.
- `hel1750-actions-menu-viewport-fit.spec.ts` and `hel1628-source-sample-label.spec.ts` have no diff against
  `e91dc6f98`, the base or `origin/main`. The branch has no backend change against main, so no limit moved.

### Phase 2: Code Review — PASS

Issues: none.

Gates, called by me on this commit: lint 0, format 0, build 0, test 0 (1483 suites, 14841 tests). No backend file changed.

**Driver's point 1, hidden logo: holds.** At 1280x400 collapsed the logo has no box; Tab runs Home, Dashboards, Data
Sources, Data Pipelines, Connectors, Assistant, Expand list, Alerts, Settings, User menu. Enter on Home opens `/home`.
A focused logo stays and goes after Tab, and the wash stays on the active item (pw-run2 case 4; the `blur` mutation
gives an offset of 44 px).

**Point 2, kept count: holds.** Measured in the running app with a real inbox entry:

| Case | Seen |
| ---- | ---- |
| Alert delivered, then a reload 7 s after the last read | no read until the 30 s mark, then `since` = kept time minus 60 s |
| A second tab opened by link in the same window | no read until the same mark, `since` = kept time |
| Both tabs then claim | 2 claims sent, 1 entry announced, message in one tab, count 1 in both |
| Reload after that | no second message, count kept |
| Entry broken JSON, a string, an array, a number, one hour in the future, or missing | one read at once |
| Session expired (cookie gone), then a page open | entry removed; the same user's next sign-in reads at once |
| Sign-out | entry removed |
| Another user signs in | reads at once, count 0 |

Blocked storage is covered by jest. The entry holds user id, unread, asOf and readAt, so "count and times only" is
correct apart from the user id, which the reuse needs.

Compared with `e91dc6f98`: `since` is never later than it was. For a link open it is the kept time, which lies before
the page's own first read; for a reload it is a minute before the kept time. So the reuse can only widen what is
announced, and the atomic claim on the server still prevents a second message. What a user can notice is the delay D5
names: after an open or reload within 30 s the count, and a message for an alert delivered around it, can come up to
30 s later than before. That is the approved trade-off, not an unnamed regression.

**Point 3, request count: 115 confirmed, derived again.** `requests-after.txt` has 124 rows. Minus 5 without a session
and minus the 4 of 8 `/sample` calls that the test fulfils itself (live-exact and live-prefix in two themes) leaves
115. The same rule gives 120 answered requests in `requests-before.txt`, which is exactly the limit, so the rule is
right. One inbox read was sent; at most two more fit in the 60 s window, hence 3 to 5 to spare. This is thin: one more
request per pipeline page (8) would break the test again.

**Point 4: holds**, see Phase 1.

Mutations: the seven patches each change one line and the output shows the expected assertion failing.
The hel1628 run is older than the last commit; since then only the rail files, the hel1574 spec and one jest case
changed, and the main merge brought no frontend or e2e file, so that run still counts.

### Phase 3: UI Review — PASS

Issues: none.

- Both themes, 1280 wide: no page scroll at 800 and 400, list open and collapsed. At 400 open: logo at 4 px, avatar ends
  at 396 px. At 400 collapsed: Home at 4 px, avatar ends at 396 px. Every button 40 px, avatar 28 px. At 800 the spacing
  is the normal 12/12/4 px. The wash lies exactly on the active item in every state.
- 390x844: no sideways scroll, bottom nav unchanged, badge shown, both themes. 768 and 1100: no overflow.
- Console: only the 401 answers of signed-out page opens; no page errors.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `lastAlertStatus.ts` `stored()`: `asOf` is checked with `Date.parse`, which accepts more than the server does. With
  `"asOf":"2027-01-01"` the page showed the kept count 9 and sent no read; that value would then go out as `since`, which
  the server refuses with 400 (`AlertInboxService.withInstant`; read in the code, not run), so that tab would keep the
  wrong count until its next page open. Helio never writes such a value, only hand editing makes it. A stricter check
  would close it.
- Not measured: `:focus` may stop matching when the whole browser window loses the focus. Then a focused logo in a short
  window with the list collapsed could go while the user is in another program, and Tab would go on from there. The
  browser test tool always emulates a focused window, so I could not show it either way. Very narrow, and Home is next.
- The PR text should name the thin room in the hel1628 test, as the design promises.
