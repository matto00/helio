## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed: `15850018dfaaeaffde421211e95a21d3b7371542` against `253fcd2bb` (`origin/main`, already merged in). I read every change on this branch since `509e9fd4f`, the commit of evaluation 2. The merges needed no conflict resolution; I did not review the merged tickets themselves.

### Phase 1: Spec Review — PASS

Issues: none.

- The three requests of `skeptic-final-1.md` are done (Phase 2).
- The dialog shows the seven lines of `texts.md` word for word and in that order, compared in the running app by script. The sentences of `texts.md` for the privacy policy and the terms are in `privacy.html` and `terms.html` word for word, compared by script as well.
- Both dates are December 8, 2026, as the owner decided.

### Phase 2: Code Review — PASS

Issues: none.

Gates on `15850018d`:

- `backend-test` (full `sbt testFull`), run by me: 1,665 suites, 17,690 passed, 0 failed, 35 canceled, exit 0. None of the canceled titles is about deletion, accounts or sign-in. Log `backend-test-1798852508548-1250271.log`.
- `lint`, `format`, `test` (1,453 and 14,879 passed) and `build`: I read the stored logs of this commit, exit 0 each.
- `check-test-rules`: OK.

All logs are in `.concertino/runs/HEL-562/gate-logs/` in the main checkout.

Judged as asked:

- **Random replacement address.** The address holds a fresh random UUID and nothing of the user id. I repeated the blocked case over HTTP: a second account registered `deleted-<victim id>@deleted.invalid` (201), the victim then got 403 for a wrong password and 202 for the right one, one job was made, and the old address could be registered again.
- **The charge given back.** When the request fails on the server, the attempt no longer counts. The test makes the request fail twelve times after one wrong password, and the count stays at one. It failed before the change (red-21).
- **The failed file deletion** logs the id of the queue row and no longer the key. The test checks that the key is in no warning (red-21).
- **The error line** has 20 px of room above the footer at 1280 and at 390 px, measured in the running app.
- **The answer that never came.** No answer, a time-out, 502 and 504 give "We could not confirm that your account was deleted. Try again." I ran the lost connection in the browser: the server closed the account, the message appeared, and trying again led to the sign-in page. One more status belongs here, see the first suggestion.
- **Statements.** I checked a sample of `evidence/statements.md` against the code, mostly rows marked true: 9, 11, 15, 21 to 24, 26, 33, 34, 38, 48, 48a, 52, 53, 59, 63, 65, 70, 71 and 75a. They hold, except for a small gap in rows 21 and 48, which the first two suggestions describe. What the code cannot show (the 7 days of backups, the 30 days of request logs) is marked so in that file, and I could not check it either.

### Phase 3: UI Review — PASS

Servers ran on 5994/8901 with `helio_hel562` and were stopped afterwards. Requests to other hosts were blocked, so the fonts are fallbacks.

- I looked at the dialog in the dark theme at 1280 and 390 px, with the message after a wrong password. It is readable and does not scroll sideways. I did not look at the light theme again in this round; the only style change since is the room around the error line.
- Wrong password, lost answer, second try and the sign-out work.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

1. **Treat a 503 as no answer, like 502 and 504.** When a request takes longer than 20 seconds, the server layer itself answers 503 and the request goes on. I reproduced it by holding the user's row for 25 seconds: the page said "Your account was not deleted. Try again.", and the account was closed a few seconds later. In production the page should not show this, because there it is on another origin than the API, and this 503 carries no CORS header (checked: an ordinary answer has one, this one has none). The browser then reports a failed request, which gives the right text. So the wrong text appears only where page and API share an origin, as in development. The fix is one more status in `failureOf` (`useAccountDeletion.ts`) and one changed line in the jest table. A 503 that Helio writes itself would then get the more careful text, which is also true. The remark in row 48 of `statements.md` should mention it.
2. **Row 21 of `statements.md` has a rare exception it does not name.** Someone with edit rights can put a form on the user's dashboard that saves into their OWN dataset. What was entered there stays in that dataset, although the text says it disappears. Nothing is lost that the text promises to keep. It belongs in the list for a later revision.

### Fixtures

My accounts of this round are at `example.test`, except one at `deleted-<victim id>@deleted.invalid`. Each was recorded with `fixtures.sh` as `created user helio_hel562/<uuid>`. Some have a deletion job pending, which runs when a server next runs on that database; the others are left for teardown. Probe files are in `.concertino/scratch/HEL-562/eval3/` in the main checkout.
