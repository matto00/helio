## Context

Verified against the tree at 4ac916090 (main):

- `helio_privileged` is created `BYPASSRLS NOLOGIN` (V34:18). The privileged pool's connections `SET ROLE
  helio_privileged` (`Database.scala:33-44`, `DbContext.scala:18-19`); `withSystemContext` runs on it.
- The app pool has no path to `helio_privileged` (`Database.scala:42`); `withUserContext` runs there under RLS with the
  `app.current_user_id` GUC.
- Covered sites (`DashboardWriteSite`) and their pools:
  - PanelPatch, PanelDelete, PanelDuplicate, PanelBatchUpdate, PanelBatchCreate, ContentsReplace: privileged pool
    (HEL-1889; HEL-1914 skeptic-design-1.md (a); `DashboardContentsOps.scala:78` `withSystemContext`).
  - DashboardPatch, AutoLayout: `DashboardFieldWriteOps.scala:67`, `withUserContext(ownerId)`, app pool, as the
    dashboard's owner.
  - FormSubmit: `DataSourceRepository.scala` append paths, `withUserContext(user.id)`, app pool, as the form's owner.
- Every site's check is `DashboardWriteAccess.requireAction` → `SELECT helio_dashboard_write_access(...)`. V150 makes
  the function SECURITY DEFINER, owned by `helio_privileged`, `SET row_security = off`, so the READ runs as
  `helio_privileged` whatever pool the caller is on.
- `DashboardWriteAccessRevoked` is recovered at all of these sites (PanelBatchWrites, PanelLifecycleWrites,
  PanelService, DashboardContentsService, DashboardFieldWriteOps:67, DataSourceRepository ~721/738).
- V150 lines 15-16 say "The same rule as the Scala predicate `DashboardWriteAccess.currentAction` (HEL-1889), which the
  parity spec `DashboardWriteAccessParitySpec` keeps in step." `DashboardWriteAccessParitySpec` is referenced nowhere
  else in `backend/`; `currentAction` is now a thin caller of the function.

## Decisions

D1. `DashboardWriteAccessRevoked`: replace "a privileged (RLS-bypassing) dashboard write" with wording that names all
covered writes and both pools: panel and contents writes on the privileged pool (`helio_privileged`, BYPASSRLS), and
dashboard field writes and the form-submit append on the app pool (RLS-bound, run as the dashboard's owner / the
form's owner, who may not be the acting user). State that the
decision comes from the V150 function, which reads as `helio_privileged` in every case. Keep the existing sentences
about rollback, mapping, and `RuntimeException` vs `IllegalArgumentException` unchanged.

D2. `DashboardWriteGuard` trait: drop "privileged" from "every covered privileged dashboard write" (same staleness, same
cause; self-approved as in-scope because the AC is "the scaladoc matches what the code does" and the guard's doc is the
same claim one hop away).

D3. V150 stays known-stale. No edit (Flyway checksums comments; editing an applied migration breaks every database that
applied it, and the dev DB is shared by every worktree). No V151: a migration that only re-issues `CREATE OR REPLACE`
or `COMMENT ON FUNCTION` to fix prose adds a deploy-time schema change, a re-own bracket under SECURITY DEFINER, and test
surface (`V150DashboardWriteAccessMigrationSpec`-style) for zero behaviour; the driver brief forbids it. The correction
is to be folded into the NEXT migration that redefines `helio_dashboard_write_access` for a real reason. Recorded:
(a) here, (b) in a short note in the `DashboardWriteAccess` object scaladoc, which is the file a reader lands on from
V150's header. HEL-1914's own evaluation-1.md already recorded the V150 comment as an accepted stale leftover.

D4. Comment-only proof: `git diff <base>...HEAD -- backend/src/main` must show only lines inside `/** ... */` or `//`
comments. Evidence: the diff itself plus a filtered check (every `^[+-]` content line, excluding `+++`/`---`, starts
with optional whitespace then `*`, `/**`, `*/` or `//`). `sbt compile` is run once as a sanity check that a scaladoc
edit did not break a comment delimiter.

D5. No test change and no red-first: there is no behaviour to fail. Stated in the PR body.

## Risks

- A broken `*/` delimiter would turn code into comment or vice versa: covered by `sbt compile` plus the pre-commit Scala
  quality check.
- Overlap with sibling lanes HEL-1915/HEL-1919: none; neither touches these two files.

## Planner Notes

- Self-approved: D2 widens scope by one word in a second file (same defect).
- Self-approved: no spec delta; no requirement changes, archive with `--skip-specs`.
- The driver's claim "the sites run as `helio_privileged`" was checked and is partly wrong: true for the six
  panel/contents sites; field writes and form submit run on the app pool. Only the function body runs as
  `helio_privileged` for all of them. The scaladoc follows the verified facts.
