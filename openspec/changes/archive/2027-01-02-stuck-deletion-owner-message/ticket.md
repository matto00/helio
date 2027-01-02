# HEL-2351: The owner is told when an account deletion gets stuck

## Description

Helio's owner gets a message, without reading logs, when an account deletion is stuck.

**Why:** A stuck deletion only writes an error line to the log, and nobody is told. The privacy policy promises deletion within 30 days. `read from code`. No release may carry account deletion before this is done (owner, 2027-01-01).

## Done when

- A deletion that keeps failing, or is not finished long after it should be, leads to a message to the owner. (fails today)
- The message names the deletion job, the step it stopped at and how long it has been waiting.
- One stuck deletion does not send a message more than once a day, also when several backend instances run.
- If the message cannot be sent, the deletion itself still goes on being retried, and the failure is logged.

## Must not

- Put the user's email address, name or content in the message or the log.
- Change how a deletion is done or retried.
- Need a production step that is not written down for the owner.

## Owner's answers (escalation HEL-2351-1798873257864-0ca77c, verified)

- Address: the owner list (`HELIO_OWNER_EMAILS`), the list Beta requests already go to. No new setting.
- When: a deletion that is unfinished 24 hours after the request, whether it keeps failing or hangs.
- Text, as shown to the owner:

```
Subject: Helio: an account deletion is stuck

An account deletion is not finished.

Job: 3f0c9a52-1b7e-4c55-9d0e-2a6f0c1d8e77
Stopped at step: sources
Waiting for: 1 day 2 hours
Tries so far: 11
Must be finished by: 31 January 2027

Helio keeps trying. To find the cause, search the log for the job number.
You get this email once a day until the deletion is finished.
```

With several, the subject says "Helio: 2 account deletions are stuck", and the five lines repeat for each. "Must be finished by" is 30 days after the request. One email lists all stuck deletions of that moment.

## Agent notes (not binding)

`AccountDeletionService.reportOverdue` finds overdue jobs and logs them; repeated failures are logged as errors in `run`. An email sender exists in `infrastructure/email/EmailSender.scala`. origin_ticket: HEL-562 (c377e3dfc, unreleased).
