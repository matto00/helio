## Why

A stuck account deletion only writes an error line to the log, so nobody notices it, while Helio promises users that a
deletion is finished within 30 days. Account deletion may not be released before the owner is told.

## What Changes

- When an account deletion is unfinished 24 hours after its request, the backend sends an email to the owner list
  (`HELIO_OWNER_EMAILS`, which already receives the Beta requests). One email lists every stuck deletion of that moment.
- Each stuck deletion is named in at most one email per 24 hours. The time of the next one is kept in the database, so
  this also holds with several instances and after a restart.
- A refused email, or email that is not set up, is logged as an error and tried again after an hour. The deletion is never
  held up by it.
- The job row records the step at the moment a worker begins it, so a job that hangs or kills its process names its step
  in the email and in the existing log line. Today only a caught failure records one.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `account-deletion`: adds the requirement that the owner is told about a stuck deletion.

## Impact

- Backend: `services/account`, `infrastructure/persistence/account`, `api/AccountDeletionWiring`, migration V183 (one
  nullable column on `account_deletions`).
- Documentation: the `HELIO_OWNER_EMAILS` and email rows of the env-vars skill, `docs/secrets-inventory.md`.
- No new setting, no new dependency, no API change, no step for the owner.

## Non-goals

- Changing how a deletion is done or retried, or what the existing log lines are sent for.
- A message when a stuck deletion finishes, or a page that shows deletions.
