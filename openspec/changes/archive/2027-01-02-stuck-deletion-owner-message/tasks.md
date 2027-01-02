## 1. Backend: safety first and the red run

- [x] 1.1 `AccountDeletionHarness`, and every other spec that builds the job or `ApiRoutes` with a deletion job, passes a `RecordingEmailSender` (`appOrigin = None`, or every sign-up records a mail) and a fixed owner list (D8)
- [x] 1.2 Write the specs of group 3 that compile against the present code (or with stubs that do nothing), run them, and commit the raw output as `red-run/*.txt` in the change folder before the implementation

## 2. Backend: implementation

- [x] 2.1 Migration V183: `account_deletions.owner_notice_after TIMESTAMPTZ NULL` (D1)
- [x] 2.2 `AccountDeletionJobRepository`: `claimNotices`, `releaseNotices`, and `renew` also writes `last_step` (D2, D3, D5)
- [x] 2.3 `StuckDeletionNotice`: text, outcomes, log lines, never failing (D3, D4, D6)
- [x] 2.4 `AccountDeletionService.runPass` calls it before the overdue report; the overdue line and the comments say "last step", also on `olderThan`; the class comment names the notice (D4, D5)
- [x] 2.5 `AccountDeletionWiring.job` and `ApiRoutes.accountDeletionJob`: sender, owner list (D7)
- [x] 2.6 Docs: `HELIO_OWNER_EMAILS`, `RESEND_API_KEY` and `HELIO_EMAIL_FROM` rows of the helio-env-vars skill, `docs/secrets-inventory.md`, `services/account/README.md`, the column in the persistence README if it lists columns

## 3. Tests

- [x] 3.1 Unit: the exact approved text for one job; the wording for two; waiting time at 24 h, 25 h, 26 h, 73 h; the date across a month end and in UTC; no step
- [x] 3.2 A job that fails at "sources": no email before 24 h; one after, to the owner list, with job id, step, tries; none on more passes, from a new instance, or 23 h later; one more after 24 h
- [x] 3.3 A job whose worker hangs at a step without failing: the email and the overdue log line name that step
- [x] 3.4 Two instances that ask at the same moment, over several rounds: one email each, with ONE job; separately, with one instance, two stuck jobs: one email that lists both
- [x] 3.5 `Reject`, no sender, and an empty owner list: an error line with the job id, a new try after 1 h and not before, and the deletion is tried again at its usual pauses and finishes once it can
- [x] 3.6 `Unknown`, `Fail` and `Throw`: an error line, no second email within 24 h, one after; `Never`: the same pass still claims and finishes a deletion
- [x] 3.7 No email and no log line of 3.2 to 3.6 holds the user's id, address or name, or an owner address; the capture also listens to the `StuckDeletionNotice` logger and asserts it saw lines
- [x] 3.8 Mutations, each shown red and saved: claim condition on `owner_notice_after` removed; `releaseNotices` left out; its "still ours" condition removed; `last_step` not written by `renew`; the send awaited in `runPass`; `Unknown` treated as `Rejected`
- [x] 3.9 The existing deletion specs, `RlsPolicyGuardSpec` and the migration guards pass; the dev-data teardown self-test still passes
