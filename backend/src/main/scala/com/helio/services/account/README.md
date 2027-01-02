# services/account

Account deletion (HEL-562). There is no data export here.

- `AccountDeletionRequestService`: the confirmation of `POST /api/account/deletion` (password or recent sign-in, second
  factor, sign-in lockout, last owner).
- `AccountDeletionService`: claims one more due job per scheduler tick, up to 3 at a time in a process (claim, lease,
  retry with backoff, log lines without personal data). A job whose lease ran out unrenewed gives up its place.
- `StuckDeletionNotice`: emails the owner list (`HELIO_OWNER_EMAILS`) about deletions unfinished 24 hours after the
  request, each job at most once a day.
- `AccountDeletionSteps`: the ordered, repeatable steps. The SQL is in `infrastructure/persistence/account/`.
