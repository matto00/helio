## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: 5782343774fad28dcb7ec1cb89ee4028ddfc8d6f, against base 000886961 (`origin/main`, resolved live). The code
changes since evaluation 1 are frontend only.

### Phase 1: Spec Review — PASS

Issues: none that block. Two plan texts lag behind the code (see the suggestions).

### Phase 2: Code Review — PASS

Gates through `run-gate.sh`: lint, format, test and build answer `REUSED`, passed on this commit (1,453 root and 14,824 frontend
tests, exit 0). The backend suite was not run again: no backend file changed since its pass on 44eb5058a (17,492 passed).

| Change request of evaluation 1 | Result |
| --- | --- |
| 1. 44 px touch area for the rule-name link | Fixed. Measured at 390 px: a short name is 44x44, a wrapped three-line name 296x54, every button 44 high. |
| 2a. Focus taken later after "Mark all as read" | Fixed. Focus goes to the page region at once, and a later new alert leaves it on "Show older". |
| 2b. Focus lost when "Show older" goes | Fixed. Focus lands on a row's Dismiss; the jest case pins it to the first new row. |

The new tests were red before the fix: 6 in `red-9-eval1-before-fix.txt`, 1 in `red-10-older-double-press.txt`, each for the
behaviour it names. The pending-focus ref is gone. The focus request is made once, and it acts only when focus is on `body`, so it
cannot take focus from a control the user has moved to.

The extra changes are sound: the re-read after a claim is one request, only when the claim returned an alert, and a second press on
"Show older" while it loads no longer shows a false failure.

### Phase 3: UI Review — PASS

Issues: none.

- Browser tests: `hel1583-glass-nav-light` and `hel813-mobile-touch-target-floor`, 43 passed, 0 failed, no rerun.
- My probe on the running app: after "Mark as read" the focus is on the row with a visible ring, a second Enter does nothing, and
  Tab goes to that row's link. Dismissing the last row moves focus to the one before. No console error.
- No sideways overflow at 390 and 320 px in both themes. The title "Alerts" is visible on desktop and phone.
- In the executor's pictures at 320 and 390 px, both themes, the count with "3" and "99+" clears the word "Me" and covers only a
  corner of the icon's outer ring.

Logs and pictures: `/home/matt/Development/helio/.concertino/scratch/HEL-517/eval2/` (`browser.txt`, `probe.txt`, `*.png`).

### Overall: PASS

### Non-blocking Suggestions

Do these two before the final review, because a spec edit after it makes that review stale:

- `DESIGN.md:700` says `.page-title` and `PageHeader` are the Settings page title. Alerts uses them now (Usage already did). Name them.
- `design.md` D8 does not mention the visible title, where focus goes after "Mark as read", "Mark all as read" and "Show older",
  or that the page also reads its list again after a claim.

For the record: an alert that resolves while the page is open keeps its old state word until the next re-read, and Retry still
drops focus to `body` (shared `InlineError`).
