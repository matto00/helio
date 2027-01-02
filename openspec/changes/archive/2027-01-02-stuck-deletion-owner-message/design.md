## Context

Checked on `c377e3dfc`. `PipelineSchedulerService` starts `AccountDeletionService.runPass` on every tick of every instance
and does not await it. `runPass` first reports jobs older than 24 h to the log (hourly per process), then claims one due job.
`account_deletions` (V182, unreleased; RLS with a deny-all policy, used on the privileged pool) has `attempts`, `requested_at`
and `last_step`. `last_step` is written only by `fail`, so a job that hangs or kills its process has none. Its only reader is the
overdue log line. `EmailSender.sendDetailed` tells `Rejected` (not sent) from `Unknown` (may have arrived).
`HELIO_OWNER_EMAILS` (`UserTierConfig.ownerEmails`) is already the recipient list of `BetaAccessService`, and is set in
production together with the email settings.

## Goals / Non-Goals

**Goals:** `ticket.md`, "Done when", with the owner's answers there. **Non-Goals:** see the proposal.

## Decisions

**D1. One nullable column, V183.** `ALTER TABLE account_deletions ADD COLUMN owner_notice_after TIMESTAMPTZ NULL`: the earliest
time of the next email that names this job. NULL: none yet. No default, no data DML; the table grant of V182 covers it. The
limit lives in the row, so it holds for all instances and restarts and goes away with the job. An in-memory limit (as
`BetaAccessService` has) would allow one email per instance and per restart.

**D2. Claim, then send.** New in `AccountDeletionJobRepository`:
`claimNotices(cutoff, now, nextAt): Future[Seq[StuckJob]]`, ONE statement: `UPDATE ... SET owner_notice_after = nextAt WHERE id IN
(SELECT id ... WHERE requested_at <= cutoff AND (owner_notice_after IS NULL OR owner_notice_after <= now) FOR UPDATE SKIP LOCKED)
RETURNING id, last_step, attempts, requested_at`. Two instances cannot both get a row: the second skips it while it is locked and
re-checks the condition on the new row after. `SKIP LOCKED` also keeps a long last transaction of a job (`removeUser`) from
holding up the pass. `cutoff` is now minus the existing `OverdueSeconds` (24 h); `nextAt` is now plus 24 h. Rows are sorted by
`requested_at`, then id. If the process dies between the claim and the send, the email for that day is missing and the next
day's is sent: late rather than twice.

**D3. What each outcome does.** `releaseNotices(ids, claimedAt, retryAt)` sets `owner_notice_after = retryAt` only where it still
equals the value this claim wrote (truncate the time to microseconds, which is what Postgres keeps).

| Outcome | Next email | Log |
| --- | --- | --- |
| accepted | 24 h | info: job ids |
| `Rejected`; no sender; no owner address | 1 h (`releaseNotices`) | error: job ids, the sender's safe reason |
| `Unknown`, a failed Future, a throw | 24 h: it may have arrived, and "once a day" wins | error: job ids, the safe reason or the exception class |

A failed `claimNotices` or `releaseNotices` is logged as an error (exception class; job ids for the release) and the pass goes on.
A job that finishes meanwhile has no row any more; the release then touches nothing. Log lines never hold the addresses or a
user id. An exception is logged through `AccountDeletionService.describe` (class only).

**D4. A separate class, `StuckDeletionNotice`** (`services/account`), with `sender: Option[EmailSender]`, `recipients: Set[String]`,
the repository and the clock. `sendDue(): Future[Unit]` never fails. It completes when the claim (D2) is made; the send and its
outcome go on by themselves, so a provider that is slow or never answers cannot hold up a deletion. `runPass` calls it before
`reportOverdue` and `claimAndRun`, so the step it reads is the one where the job stopped, not one of a try that this pass starts.
It runs on every pass without a process-side limit: one small read, as the overdue check makes today; the table holds a row only while a deletion is open.
`AccountDeletionService` takes it as a required constructor parameter, so a caller cannot leave it out without noticing.

**D5. The step.** `renew` also writes `last_step`, with the step name the service holds (`step`), in the same UPDATE and under the
same lease condition. `fail` stays. `last_step` then means "the step last begun", for a caught failure the same value as today.
The wording "last failed step" in the overdue log line becomes "last step". Nothing reads `last_step` to decide anything, so how a
deletion is done or retried does not change. A job that was never claimed has no step: the email says `none yet`.

**D6. The text** is a pure function in the companion object, exactly the owner-approved text in `ticket.md`.
- Waiting time: whole hours since the request, as `1 day 2 hours`, `1 day`, `3 days 1 hour` (a zero hour part is left out).
- Date: request plus 30 days, in UTC, `d MMMM yyyy`, `Locale.ENGLISH`.
- Several jobs: subject `Helio: 2 account deletions are stuck`; first line `2 account deletions are not finished.`; the five lines
  once per job with an empty line between; last line `You get this email once a day until the deletions are finished.` The line
  "search the log for the job number" stays as it is.
- It is built only from the values of D2. It cannot hold a user id, because `StuckJob` has none.

**D7. Wiring.** `AccountDeletionWiring.job` builds the notice from `core.emailProvider.sender` and
`core.userTierConfig.ownerEmails`. `ApiRoutes.accountDeletionJob` and `job` get an `ownerEmails` parameter with that default, for specs.
No new environment variable and no step for the owner.

**D8. No spec may send a real email.** `AccountDeletionHarness` builds `ApiRoutes` without an `emailProvider`, which means
`EmailProvider.fromEnv()`. With a developer's settings its overdue specs would now send real mail. The harness passes a
`RecordingEmailSender`, as does every other spec that builds the job. This comes BEFORE the notice is wired.

**D9. Tests** (backend only, no browser test; the cheapest that sees each fault). Pure unit spec for the text. The rest is
`AccountDeletionStuckNoticeSpec` on `AccountDeletionHarness` (real Postgres, production shape of RLS, movable clock): a file of
its own, as `AccountDeletionRetrySpec` would pass the file budget and its cases need an empty job table each.

## Risks / Trade-offs

- [A deletion that runs right now for a later try can show an early step] -> The notice is claimed before this pass's own claim;
  another instance's running try can still be seen for some seconds. Accepted: the job number and the log stay right.
- [A connection failure means no email until the next day] -> Logged as an error; 29 days of the promise are left. Trying sooner
  could send twice in a day.
- [Everybody on the owner list gets the email and sees the other addresses] -> As with the Beta requests today; the owner chose it.
- [Running instances of the older version during a rollout] -> They ignore the new column.

## Planner Notes

- Self-approved: one email for all due jobs (shown to the owner); the one-hour pause after a refusal (shown to the owner); 24 h
  after an unknown outcome; the wording for several jobs beyond the subject; `none yet`.
- The driver's brief called the use of `HELIO_OWNER_EMAILS` a new meaning. The code and `docs/secrets-inventory.md` show it is not.
- V183 is reserved for this ticket; check `origin/main` again right before the merge.
