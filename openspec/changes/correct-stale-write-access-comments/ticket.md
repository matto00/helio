# HEL-1922: Correct stale comments about the dashboard write-access rule after HEL-1914

## Description

HEL-1914 moved every dashboard write re-check onto the V150 function `helio_dashboard_write_access`. Two comments now
describe the old state:

- The V150 migration's header comment still names the removed Slick query and the removed parity spec. A Flyway
  migration cannot be edited after it is applied, so this can only be corrected in the next migration that redefines
  the function (`CREATE OR REPLACE` with an updated `COMMENT ON FUNCTION`), or recorded as known-stale.
- The `DashboardWriteAccessRevoked` scaladoc says "privileged (RLS-bypassing)". This predates HEL-1914; check it against
  the pool's actual role and correct it.

## Acceptance criteria

- The scaladoc matches what the code does.
- The V150 header is either corrected through a later migration or a note records why it stays as is. V150 itself is
  not edited.

## Driver brief (binding for this run)

- Correct the scaladoc, citing the role/pool facts verified against the repo.
- V150: do NOT edit it and do NOT add a migration only to change a comment. Record in this change's design notes, and
  in a short note beside the implementation in `DashboardWriteAccess.scala`, that the V150 header is known-stale and
  why. If a migration seems warranted, escalate instead.
- Comment-only: `git diff -- backend/src/main` contains only comment/scaladoc lines. No test change; red-first does not
  apply to a comment-only change (say so in the PR rather than manufacturing a red).
