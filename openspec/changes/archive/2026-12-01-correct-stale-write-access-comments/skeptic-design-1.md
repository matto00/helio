## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 4ac9160908a5226dff2b239d7a0a374cf717cf5f (worktree clean apart from the untracked change dir).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/stale-write-access-comments/HEL-1922`.
- **Stale text exists as claimed**:
  - `DashboardWriteAccess.scala:22`: "HEL-1889: a privileged (RLS-bypassing) dashboard write found, ...".
  - `DashboardWriteGuard.scala:26`: "The one seam every covered privileged dashboard write passes through".
  - A grep of `backend/src` for `privileged.{0,20}dashboard write`, `RLS-bypassing) dashboard` and
    `DashboardWriteAccessParitySpec` finds exactly these two Scala lines and V150:16. No other stale site is missed.
- **V150 header**: lines 15-16 say "The same rule as the Scala predicate `DashboardWriteAccess.currentAction`
  (HEL-1889), which the parity spec `DashboardWriteAccessParitySpec` keeps in step." V150 lines 23-24 already say "NEVER
  EDIT THIS FILE once applied anywhere: Flyway checksums comments too". There is no V151.
  `DashboardWriteAccessParitySpec` is referenced nowhere else in `backend/`. `currentAction`
  (`DashboardWriteAccess.scala:37-46`) is now only a mapping over `SELECT helio_dashboard_write_access(...)`.
- **Roles and pools**:
  - V34 creates `helio_privileged BYPASSRLS NOLOGIN`.
  - `application.conf:106` sets the privileged stanza's `connectionInitSql = "SET ROLE helio_privileged"`.
  - `Database.scala` `initPrivileged` scaladoc: "The app pool ... has no path to `helio_privileged`".
  - `DbContext.scala` describes the app pool as no BYPASSRLS plus a `SET LOCAL app.current_user_id` GUC.
  - V150 is `SECURITY DEFINER`, re-owned to `helio_privileged`, with `SET row_security = off`.
- **Pool for each site** (guard.require call, then the context that encloses it):
  - PanelPatch: `PanelPatchOps.scala:47` -> `withSystemContext` (:53).
  - PanelDelete: `PanelRepository.scala:232` -> `withSystemContext` (:231).
  - PanelDuplicate, PanelBatchUpdate, PanelBatchCreate: `PanelMutationRepository.scala:81/157/190` -> `withSystemContext` (:88/162/195).
  - ContentsReplace: `DashboardContentsOps.scala:68` -> `withSystemContext` (:78).
  - DashboardPatch and AutoLayout: `DashboardWrites.scala:64` and `AutoLayoutService.scala:103` -> `writeFields` ->
    `DashboardFieldWriteOps.scala:67` `withUserContext(ownerId)`.
  - FormSubmit: `DataSourceRepository.scala:794`, inside `appendBuiltRow`/`appendBuiltRowKeyed` ->
    `withUserContext(user.id)` (:719/737).
  - These match design.md's Context exactly. The planner was also right to call the driver's "the sites run as
    `helio_privileged`" premise only partly correct.
- **Recover sites**: `DashboardWriteAccessRevoked` is recovered at PanelBatchWrites:67/114, PanelService:340,
  PanelLifecycleWrites:66, DashboardContentsService:110, DashboardFieldWriteOps:67 and DataSourceRepository:721/738.
  This matches the design.
- **HEL-1914 precedent claim**:
  `openspec/changes/archive/2026-12-01-single-dashboard-write-access-rule/evaluation-*.md:13-14` says: "apart from V150's
  header comment. That comment is stale, but leaving it was an accepted decision: V150 must not be edited." Confirmed.
- **D3 against the AC**: the AC is "The V150 header is either corrected through a later migration or a note records why
  it stays as is. V150 itself is not edited". D3 takes the second branch. It records the reason (Flyway checksums, a
  shared dev DB, and a comment-only migration adds schema/deploy/test surface for no behaviour) in design.md and in a
  code note in the `DashboardWriteAccess` object scaladoc. The plan also defers the real correction to the next real
  redefinition of the function. The AC is satisfied, and the plan matches the driver brief: no migration, and a note
  beside the implementation.
- **D1/D2 targets**: these are the correct, and the only, two stale Scala sentences. D2 widens scope to the guard, but
  that line makes the same false claim, so it is in scope under "the scaladoc matches what the code does".
- **AC coverage and scope**: tasks 1.1-1.3 cover both ACs. 2.1-2.3 give the acceptance signals: the comment-only diff
  filter, `sbt compile`, and a clean diff over the migration and test trees. There are no placeholders or TBDs, the
  proposal, design and tasks do not contradict each other, and no contract/spec delta is needed (comment-only).

### Verdict: CONFIRM

### Non-blocking notes

1. D1 wording precision: "on the app pool (RLS-bound, as another user)" is not always true. A field write runs as the
   dashboard's owner, and a form append runs as the form's owner. Either may be the acting user (an owner patching their
   own dashboard, or an owner submitting their own form). Prefer "as the dashboard's owner / the form's owner, who may
   not be the acting user". That keeps the scaladoc literally true, which is the AC.
2. proposal.md says HEL-1914 "deleted that predicate". More precisely, HEL-1914 deleted the Slick predicate, but the
   name `currentAction` survives as a thin caller of the function. The V150 known-stale note should say that (as
   design.md's Context already does), so a reader landing from V150 is not told `currentAction` no longer exists.
3. D4 filter: an added blank line inside a scaladoc block appears as `+` followed by ` *` and passes. A truly empty `+`
   line would fail the filter even though it is harmless. If that happens, read the diff rather than treating it as a
   code change.
4. The existing `DashboardWriteAccess` object scaladoc (lines 28-34) already uses accurate pool wording. Keep the
   `DashboardWriteAccessRevoked` rewrite consistent with it rather than restating it differently.
