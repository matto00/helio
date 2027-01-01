## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `f3e54815e1a6fa0d231725608811ae4ffdefc7b4` against the live base `5de2b00ecc29f5a4c54bc933d0b1fff74cb75180`.
Own probe: `/home/matt/Development/helio/.concertino/runs/HEL-2348/evidence/.concertino/scratch/HEL-2348/skeptic-f1/`
(`probe.txt`, `dark-400-avatarfocus.png`, `light-400-menu.png`).

### What I verified (with evidence)

| Done when | Evidence |
| --- | --- |
| 1280x400 does not scroll, dark and light, every item visible | `pw-run2.txt` (hel1750 and the new hel1574 case, 18 passed); evaluator's `probe.txt`: scroll 0, last item ends at 396 px. With "Expand list" shown the logo is hidden, which rests on the owner's answer as relayed by the driver, not on a recorded answer |
| Gaps shrink only in a short window | `AppRail.css`; my probe at 440, 441, 460, 461, 508, 509 px, both themes: no scroll, logo 40 px or hidden, avatar always inside; 12/12/4 spacing unchanged at 800 |
| Cause of the missing label proven, label appears in every case | `requests-before.txt`: 120 answered, then 11 answers 429 from +29.6 s on, 18 inbox reads. `requests-after.txt`: no 429, 1 inbox read. `pw-1628-after.txt`: 3 passed |
| A real user who opens pages quickly is covered, with a test red first | Kept check in `lastAlertStatus.ts`; `red-jest.txt`: 8 new cases failed on the old code; my probe: 6 full page opens send 1 inbox read |
| Three tests unchanged | `e2e/hel1628*` and `e2e/hel1750*` have no diff against base or `origin/main`; no backend, CI or Playwright config change, so no limit moved |
| Nightly run on the branch green | NOT met yet: task 2.5, after the push and before the merge |

**Driver's points**

- Hidden logo: `display: none` takes it out of the tab order; Home stays first in the order and opens `/home`. A focused
  logo stays until the focus moves on. Holds, with the narrow exception in note 2.
- Kept count: user id is compared on read; cleared by the session-reset hook. In my probe a sign-out in one tab removed
  it, and a second open tab did not write it back in 33 s (it went to `/login`). `since` is the kept time or a minute before it on a reload, so never
  later than the page's own first read would have given: nothing is lost by the reuse. The server's claim keeps one
  message per alert (evaluator's two-tab run: 2 claims, 1 message). "Check now on any bad value" holds except for
  note 1.
- Mutations: I read all seven patches and outputs; each fails on the expected assertion.

**Gates:** lint, format, test (1483 suites, 14841 tests) and build answered with exit status 0; spot check: `SPOT-CHECK PASS build`.
The hel1628 run predates the last commit; since then only the rail files, the hel1574 spec and one jest case changed.

**Design:** the compact rail keeps icon size, wash and badge. The avatar's focus ring is whole above a hovered Settings
button, and the user menu fits at 400 px. Only space tokens are used. Both themes match.

### Verdict: CONFIRM

It covers this commit. The green nightly run is still owed before the merge.

### Non-blocking notes

1. `lastAlertStatus.ts` `stored()` accepts any `asOf` that `Date.parse` reads, for example `2027-01-01`. Helio never
   writes such a value, but a hand-edited one would be sent as `since` and refused (by reading, not run) until the next page open.
2. `:focus` may stop matching when the whole browser window loses the focus (not measured). A focused logo in a short,
   collapsed window would then go; Home is the next stop, so little is lost.
3. The hel1628 test has only 3 to 5 requests to spare. One more request per pipeline page breaks it again. The PR text
   should say so.
