# infrastructure/persistence/account

Account deletion (HEL-562).

- `LiveAccountGuard`: every writer that could open access without a live session goes through it.
- `AccountDeletionRequestRepository`: the request transaction (privileged).
- `AccountDeletionJobRepository`: claim, lease, failure, the owner-notice times and the last transaction (privileged).
- `AccountOwnedRowsRepository`: the user's own rows, AS THE USER and with an owner predicate.
- `AccountSharedRowsRepository`: the only work on rows other users own (hand-over, placeholder source; privileged).
- `OtherUsersPanels`: what happens to another user's panel on an Output of the deleted user.
