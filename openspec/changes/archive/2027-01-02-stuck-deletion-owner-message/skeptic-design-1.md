## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `c377e3dfc2fb87a541f2afb85e14c9b6aea34cf9` plus the untracked change folder. No tests were run: there is no code to run at this gate. Every statement below comes from reading the source, unless marked otherwise.

### What I verified (with evidence)

- **Owner's answers.** `concertino verify HEL-2351-1798873257864-0ca77c` exits 0 with status `owner`. The raised context in `events.jsonl` holds the same text, address and 24 hours as `ticket.md`, and also shows the owner "one email lists all", "at most one per 24 hours" and "about an hour later".
- **Premise.** `AccountDeletionService.reportOverdue` and `run` only write log lines. `last_step` is written only by `AccountDeletionJobRepository.fail`, so a hung or killed job has none today. Its only reader is `olderThan`, used by the overdue log line (`git grep last_step`).
- **D1.** V182 is the newest migration. Its grant is on the table, so it covers a new column. The table is deny-all, and the repository uses only `withSystemContext` (privileged pool, one transaction). A nullable column does not disturb the dev-data seed (`scripts/dev-data/selftest/seeds.mjs:247`).
- **D2.** One `UPDATE ... RETURNING` over `FOR UPDATE SKIP LOCKED` gives each row to one instance: a locked row is skipped, and a row updated meanwhile is re-checked against the condition. One deletion is therefore named at most once per 24 hours, across instances and restarts.
- **D3.** `EmailSender.sendDetailed` tells `Rejected` from `Unknown`. `HttpResendEmailSender` turns every transport failure into `Unknown` and has connect, idle and read timeouts, so a real send always ends. A conditional release on the written time, truncated to microseconds, is sound.
- **D4.** The scheduler starts `runPass` every 30 s without awaiting it, and a pass reaches the notice before `takePlace`, so held jobs cannot block the email. Sending is detached. "Never fails" also covers a failed claim. Retry pauses, leases and claims are untouched.
- **D5.** `run` sets `step = name` before `keepLease()`, so writing it in `renew` names the step last begun. The row count that `renew` returns keeps its meaning. A worker that lost its lease writes nothing.
- **D6.** 1 January plus 30 days is 31 January 2027, as in the approved example. The returned columns contain no user id.
- **D7.** `core.emailProvider.sender` and `core.userTierConfig.ownerEmails` exist and are what `BetaAccessService` uses. `cd-backend.yml` injects the owner list and the Resend key. `HELIO_EMAIL_FROM` lives on the service and is recorded as set in production in `docs/secrets-inventory.md`. I did not check production. If it were missing, the hourly error line of D3 would say so.
- **D8.** All specs that build the job extend `AccountDeletionHarness`, whose `ApiRoutes` gets no `emailProvider` today. One builds `AccountDeletionService` directly (`AccountDeletionRetrySpec:134`). Task 1.1 covers both. `RecordingEmailSender` already has Accept, Reject, Unknown, Never, Hold, Fail and Throw.
- **Acceptance criteria to tasks.** Message on failing or unfinished: 3.2, 3.3. Contents: 3.1, 3.2. Once a day, several instances: 3.2, 3.4. Failed send: 3.5, 3.6. No personal data: 3.7. Retries unchanged: 3.5, 3.6, 3.9. No unwritten production step: D7, 2.6. Each guard has a mutation in 3.8.
- **Contract.** No API or schema change. The spec delta adds one requirement and contradicts none of `openspec/specs/account-deletion/spec.md`.
- No placeholder, deferred decision or scope drift found.

### Stated selection criterion
"The limit lives in the row, so it holds for all instances and restarts and goes away with the job. An in-memory limit (as `BetaAccessService` has) would allow one email per instance and per restart."

### Verdict: CONFIRM

### Non-blocking notes
- **A split email is possible in a tiny window.** With two due jobs, a second instance that starts its claim between the first one's two row locks, or a job whose row is just being renewed, leads to two emails that each name one job. Each job is still named once, so the ticket's rule holds. The spec's "One email SHALL list all deletions that are due for a message at that moment" is absolute; "all deletions one pass finds due" would be exact. In task 3.4, test the two-instance race with one job, and "one email lists both" with one instance: combining them could flake.
- **Two deletions requested at different times get separate daily emails.** Each email then has the singular subject, although two deletions are stuck. That follows from "24 hours after the request" together with "named once per 24 hours"; the delta says "due for a message", which is right. Do not count on the plural form being common.
- **A job that kills its process** can, if its claim falls in the same pass as the notice, take the unsent email with it, and the next comes a day later. D2 accepts this loss in general. With a 10-minute lease and a 30 s tick, the two seldom fall in one pass.
- **`claimNotices` or `releaseNotices` can fail themselves.** D3's table does not list this. Log it as an error with the exception class (and the job ids for the release), and let the pass go on.
- **Log capture in the specs.** `AccountDeletionRetrySpec.logged` listens only to the logger of `AccountDeletionService`. For 3.5 to 3.7 it must also capture `StuckDeletionNotice`, or the "no personal data" check examines nothing of the new lines. Assert that the captured lines are not empty.
- **Harness provider.** Pass `appOrigin = None`. With an origin, every `register` would also record a verification email and disturb the counts.
- **Comments to update with D5.** `AccountDeletionJobRepository.olderThan` says "last failed step"; the class comment of `AccountDeletionService` should mention the notice.
