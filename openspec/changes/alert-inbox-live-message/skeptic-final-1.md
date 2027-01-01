## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: f5637909f4cb9547c2691f0e3babe1fc247ef117, against base 000886961 (`origin/main`, resolved live; nothing newer on it,
and its highest migration is V180).

### What I verified (with evidence)

Evidence folder: `/home/matt/Development/helio/.concertino/runs/HEL-517/evidence/.concertino/scratch/HEL-517/skeptic/`
(`p.txt` is my live probe with two new users, `rls.sql` my database probe, `s/` the pictures).

**Each `Done when` point**

| Point | Evidence |
| --- | --- |
| Inbox entry, unread, count in the navigation | `AlertEventRepository.upsertFiringInternal` writes event and entry in one transaction. Live: the bell reads "Alerts, 1 unread" in both tabs; the phone shows the count on Me and in its menu. |
| Read lowers the count, dismiss removes, firing state untouched | `AlertInboxRepository` updates only `alert_inbox_entries`. Live: four dismissals by keyboard, and all four events still `firing`. Route test compares the event row before and after. |
| One message, no reload, several tabs or instances | `announce` is one claiming UPDATE over locked rows. Live, two visible tabs: one claim of count 1, message in one tab only. After a re-fire and a reload: no claim, no message. The test that races two claims on a held row was red without the row lock. |
| A re-fire does not flood | Live: the list answer was byte for byte the same after a second breach. |
| Another user sees nothing | Live through the API: count 0, empty list, 404 on read and dismiss (same as an unknown id), nothing announced, the owner's entry still unread; signed out answers 401. Database: with a new role without superuser or BYPASSRLS, the owner saw 4 of 154 rows and none of others'; the other user saw 0, changed 0, deleted 0, and the insert was refused by the policy. |
| Phone, keyboard, empty, loading, error | Looked at empty, filled, menu and message. Focus went to the next row's Dismiss, and to the page region after the last one. Loading and error are held by a jest case and evaluation 1. |
| Email and push later | `AlertDeliveryDispatcher` takes a list of channels; the engine calls it once, after the commit. |

**Must not slow or fail a run.** Nothing waits for the dispatcher, and a throwing, failing or hanging channel was tested. The only
addition to what the run already waits for is one row and a rule lock, capped at 3 s. Running out of time is caught and logged per rule.

**Never stored without its entry.** Red evidence 1 shows the tests failing when the entry was written after the store; a refused
entry now stores no event, and the next breach stores both.

**Gates.** Stored logs read: backend 17,492 passed, 0 failed, 27 canceled, exit 0, with the alert and V181 specs in it; frontend
1,453 and 14,824 passed; lint, format, build exit 0. Spot check run by me: `SPOT-CHECK PASS build`. The earlier backend run had 2
failures, fixed by 44eb5058a (two test-source guards). Red evidence 1 to 10 names the behaviour each test guards.

**Looks.** Alerts beside Settings and Connectors, both themes, 1280 and 390 px. Same title, canvas, cards and buttons; neutral count;
severity by icon and word; unread by dot, weight and a spoken word. No sideways break, no console error. The phone title, which
evaluation 1 left to me, is now visible and right. The count on Me clears the word.

### Verdict: CONFIRM

### Non-blocking notes

- Home still says "All quiet: nothing failed or needs you." while a critical alert is unread (`s/toast-light-1280.png`). Home's text is
  outside this ticket, but the two now disagree on one screen. Worth a follow-up.
- On the desktop the count on the bell sits at the very edge of the rail. Readable, but "99+" has little room. For the morning list.
- `DESIGN.md` §5 says Alerts is "reached from the user menu"; that holds on the phone only. Not worth a commit.
- For HEL-532 and HEL-526: retries live in memory, so a restart between tries loses an email or push. The in-app entry is not affected.
- Check `origin/main` for V181 again right before the merge.
