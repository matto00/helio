## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed: `15850018dfaaeaffde421211e95a21d3b7371542` against `253fcd2bb` (live `origin/main`; its newest migration is V181, so V182 is free).

Nothing has to change before the merge. Five notes follow that do not block it.

### What I verified (with evidence)

**The three change requests of `skeptic-final-1.md`**

1. *Blocking a deletion through the replacement address*: resolved. The address holds a fresh random UUID (`AccountDeletionRequestRepository.close`). In my live run somebody registered `deleted-<victim id>@deleted.invalid` first, and the victim's deletion still answered 202. The charge is given back when the request fails on the server (`AccountDeletionRequestService.submit`). The new test makes the request fail twelve times, expects the count to stay at one, and then signs in.
2. *The sentence about panels*: resolved. The dialog names the exception, and `AccountDeletionOtherUsersSpec` holds the case (`u-shows-own`).
3. *Privacy policy*: resolved. Sections 5, 6 and 7 and the sentence in the terms are there word for word.

The three notes of round 1 are settled as well: a failed file delete logs the queue row id, and the error line has room above the footer. The third one only named what I had not tested.

**Gates.** The newest stored logs of `lint`, `format`, `test`, `build` and `backend-test` all end with exit status 0. The backend log has 1,665 suites, 17,690 passed tests, 0 failed, 35 canceled, and every `AccountDeletion*Spec` suite is in it. The spot check ran `format` again: `SPOT-CHECK PASS format`.

**Other people's data.** I read every statement of the request and the job, and the list of all foreign keys of the migrated schema. Each statement that deletes or hands over names the user id, or an id that was selected by it. The user row cannot go while the person owns a source, and a source cannot go while a pipeline has a root on it. In my live run an editor had added their own source, a step and an Output to another user's pipeline. After the deletion that pipeline had its two saved rows, the Output belonged to the pipeline's owner, the source list showed "Removed source", and the next run failed and left the saved rows alone.

**After the 202.** The session, a new sign-in with the old password and a new subscription to run events were all refused (401). Nothing is written by the writers that could open access without a live session: each takes the user row's lock and then checks the mark in a second statement. Rotating a connected app's token takes the same lock first. One thing outlives the 202, see note 1.

**Finishing.** Read in the service and the job repository: the attempt counts at the claim, a lease is renewed before every step and item, there is no attempt limit, an error is logged from the third failure, and every hour for a job older than a day. Two instances cannot hold one job (`SKIP LOCKED` and the lease). Every file-bearing row queues its key before it goes, and once more for a day later.

**Proofs under row level security.** The harness migrates as a role without SUPERUSER and BYPASSRLS, uses that role for the app pool and `helio_privileged` for the other, and adds no blanket grant.

**Coverage test.** It fails for any public table that is neither seeded nor in the list with reasons, and its second test creates such a table and expects it to be named.

**Audit.** In my live run the new rows of failed sign-ins and of the lockout held a reason and the account id. The deletion entry had empty metadata.

**Migration beside an older revision.** It only adds: one nullable column, one table, one column with a constant default. The older code ignores them and finds no address, password or Google id on a closed account. Its file drain puts a file that another user's saved rows name off by an hour instead of deleting it, so the new revision still finds it.

**Texts.** I compared the seven lines of the dialog and the sentences of the privacy policy and the terms with `texts.md` by script in the running app: equal. Both dates are December 8, 2026. I read every row of `evidence/statements.md` that is marked "left for a later revision". None makes an approved text untrue in a way that harms somebody who decides on it. They are rare cases, other people's own records, leftovers in the person's own browser, or things the code cannot show.

**Page.** I looked at screenshots of the section, the dialog, the message after a wrong password and the notice on the sign-in page, taken in the light and dark themes and at 1280 and 390 px between them. They are readable, use the same buttons, modal and spacing as the rest of Settings, and nothing scrolls sideways. The only console line was the browser's own one for the refused wrong password. Requests to other hosts were blocked, so the fonts are fallbacks.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-562/evidence/.concertino/scratch/HEL-562/skeptic2/` (`probe.log`, `stream.log`, `ui.log`, their scripts, three screenshots).

### Not verified

The exchange with Google's token address, anything in production, and what the code cannot show: the 7 days of backups and the 30 days of request logs.

### Verdict: CONFIRM

### Must change before the merge

None.

### Need not change before the merge

1. **An open stream of run events outlives the 202.** A person with view access had `GET /api/pipelines/:id/run-events` open and deleted their account. The stream went on and still delivered the events of the other user's next run (`stream.log`). It carries the run id, the status, node ids and row counts, no rows. It is older than this ticket and applies to every sign-out and withdrawn share. The sibling `DashboardRunEventsStream` already checks its access again within 15 seconds; the same check belongs here.
2. **Somebody who knows the address can delay a deletion.** Failed sign-ins by others lock the address, and the confirmation then answers 429 with "Try again in 15 minutes", also for the right password. This is the existing sign-in lockout, it is in the approved design (D6), and it has to be kept up to keep blocking. Counting confirmations under a key of their own (the user id) would end it.
3. **A stuck deletion is only as visible as the error log.** The job logs errors within minutes and then hourly, without personal data. I found no alert on errors in the repository's docs or infrastructure files. The 30 days in the text depend on somebody reading the log, so an alert on "Account deletion job" errors should be set in production before real users delete accounts. Files that cannot be deleted are warnings and a count in the queue.
4. **503 written by the server layer after 20 seconds**: known from `evaluation-3.md`. I agree with its suggestion and that it can wait.
5. **Row 15 of `statements.md`** calls "You are signed out everywhere at once" plainly true. Its remark already names the stream of note 1.

### Fixtures

Eight accounts on `helio_hel562`, seven registered at `example.test` and one at `deleted-<victim id>@deleted.invalid`, each recorded with `fixtures.sh` as `created user helio_hel562/<uuid>`. Two were removed by their own deletion jobs. Two have a job pending, which runs when a server next runs on that database. Four are left for teardown. The servers are stopped.
