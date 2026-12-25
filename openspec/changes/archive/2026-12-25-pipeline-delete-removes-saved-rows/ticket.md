# HEL-2265: Deleting a pipeline leaves its saved rows in the database

## Description

Deleting a pipeline does not delete the rows its runs saved in `node_snapshots`. The table has no foreign key to
`pipelines` (on purpose, see the comments in V94 and V98), and neither delete path clears it. The user can no longer see
the rows, but their data stays in the database.

Evidence (2026-12-25): the shared dev database holds 3,085,791 such rows, about 1.4 GB. Production has not been checked.
V98 removed such rows once, so anything deleted since then may have left more.

Found while designing HEL-2257 (Twitch), where such rows can hold other people's names. HEL-2257's flag stays off until
this is fixed. Priority High; labels Follow-up, Bug.

## Acceptance criteria

1. Every path that deletes a pipeline also deletes its saved rows, in the same transaction. That includes deletes through a
   parent object, an undo or a replace.
2. A run that is still writing cannot bring rows back after the delete.
3. The neighbouring tables that also have no foreign key, or that hold copies of rows (`node_payload_history`,
   `output_snapshot_history`, `binary_refs`, stored files), are checked, and each one is reported as covered or not.
4. Tests on an ordinary pipeline, red first, including the concurrent-run case, and under a non-superuser database role.
5. A one-time cleanup of rows already left behind is PROPOSED only. It deletes production data permanently, so the owner
   approves it separately. The owner gets a read-only count query to run first.

## Limits set for this run

- Nothing that deletes already-left-behind rows ships in this change: no migration, no job.
- The leftover rows in the shared dev database are never touched, and nothing is tested against that database.
- No migration is expected. A migration number must be asked for first.
