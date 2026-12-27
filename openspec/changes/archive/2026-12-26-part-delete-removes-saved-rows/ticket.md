# HEL-2272: Deleting a step, an Output or a source leaves its saved rows until the pipeline is deleted

## Description

HEL-2265 makes a pipeline delete remove the rows its runs saved in `node_snapshots`. Smaller deletes inside a pipeline that stays still leave rows behind. The user can't see them any more, but they stay until the whole pipeline is deleted.

Leaves rows behind: deleting a step; deleting an Output; deleting a data source that feeds one of several roots (all three shown by a probe); a draft save that removes steps under a root that is kept (from reading the code). Removing a root in the editor already cleans up its rows.

This matters more for sources that hold other people's names, such as Twitch followers (HEL-2257). Priority: Medium. Follow-up of HEL-2265.

## Acceptance criteria

1. Each of these deletes also removes the saved rows that nothing can read any more, in the same transaction.
2. A run that is still writing can't bring them back. Reuse the approach from HEL-2265.
3. Rows that a remaining step or Output still reads are kept, with a test.
4. Tests run under a non-superuser database role.

## Rulings and scope (relayed by the driver)

- Owner's form answer, 2026-12-26, relayed by the driver, on Undo of a draft save that removed a step or an Output: show "not run yet". "The Output stays empty until the next run. No extra code, and it matches the docs."
- Rows already left behind are out of scope: no clean-up migration, no query against production.
- A run in flight must not bring rows back after a root removal either. That is in scope.
- Check what the "Saved." message and the restored Output say after an Undo.
- The delete must stay fast and hold no lock for long: measure it.
- Migration number: V174.
