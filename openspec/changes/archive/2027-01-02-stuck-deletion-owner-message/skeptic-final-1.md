## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `c377e3dfc2fb87a541f2afb85e14c9b6aea34cf9...5a89f16558f62a6d8df4aeb72540c0d7a4c0a1ca`. The base was resolved live. After a fetch, `origin/main` is the same commit and its newest migration is V182, so V183 is free.

### What I verified (with evidence)

**Owner's answers.** `concertino verify HEL-2351-1798873257864-0ca77c` exits 0 with status `owner`: owner list, 24 hours, text as shown.

**Acceptance criteria**
- **A failing or unfinished deletion leads to a message: met.** `claimNotices` selects on `requested_at` and the notice time only, so failing, hanging and never claimed jobs are all found. `runPass` calls it before a place is taken, so three hung jobs cannot block it. `Main.scala:361` passes the job to the scheduler, which starts a pass on every tick without awaiting it. Specs: "keeps failing" (nothing at 23 h 11 min, one email at 24 h 11 min) and "hangs without failing".
- **Job, step and waiting time: met.** `StuckDeletionNotice.message` gives the approved text; the unit spec compares the whole text. `run` sets `step` before `keepLease()`, and `renew` now writes it, so a hung job names the step it began last.
- **Once a day, several instances: met.** The time of the next email is taken in one `UPDATE ... RETURNING` over `FOR UPDATE SKIP LOCKED`. I read the evaluator's two patches that make the claim non-atomic and their six raw outputs: each run is red in "two instances ask at the same moment", with one email too many. The test can fail for the right reason.
- **A failed send leaves the deletion alone and is logged: met.** The send is not awaited. Refused, no sender, no address, unknown, failed Future, throw and never answering each have a case. A failing claim or release is caught and logged.

**Must not**
- **No personal data: met.** `StuckJob` holds no user id. Exceptions are logged by class only. The provider's refusal reason holds only the HTTP status. The specs check emails and lines of both loggers for user id, address, name and owner addresses, and first assert that lines were captured.
- **Deletion and retries unchanged: met.** Claim order, lease, pauses and steps are untouched in the diff. `last_step` is read only by the overdue log line and the email.
- **No unwritten production step: met.** No new setting. `cd-backend.yml` maps the owner list and the Resend key, and `deploy-backend.sh` refuses to run without `HELIO_EMAIL_FROM`. I did not check production.

**Proof**
- The run before the implementation is red in 16 of 16 cases. All six mutation patches change the code they claim to change, and each saved output is red in the case it targets.
- No spec can send real mail: the harness passes `RecordingEmailSender`, and every spec that builds the job extends the harness.
- Test rules: backend tests only.

**Gate `backend-test`: REUSED**, same code and commit. I read the log `.concertino/runs/HEL-2351/gate-logs/backend-test-1798878789862-4066255.log`: `cd backend && sbt testFull`, exit status 0, 17707 succeeded, 0 failed, 35 canceled, 1667 suites, 0 aborted. No canceled line names a deletion spec. All 12 cases of `AccountDeletionStuckNoticeSpec` and all 5 of `StuckDeletionNoticeSpec` are in it.

**Spot check: NOT done.** `backend-test` is the only recorded gate, so the script would have run the 48-minute suite again. My brief said not to repeat it. Independent support is the evaluator's own separate run of the notice and retry specs (22 of 22, `evidence/eval-1/eval-clean.txt`).

**UI:** no frontend change; no server started. No fixture rows created.

### Verdict: CONFIRM

### Non-blocking notes
- Any error status from the email provider counts as "not sent" and is tried again after an hour. That is the existing, documented contract of `EmailSender`, and the spec follows it.
- `AccountDeletionHarness.deletionJob` has an `owners` parameter that no caller uses.
