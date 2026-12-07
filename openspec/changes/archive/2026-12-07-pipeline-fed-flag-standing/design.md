## Context

- `DashboardService.findAllWithPipelineFedFlag` (services/dashboards/DashboardService.scala) loads the page, then calls
  `DashboardRepository.pipelineFedDashboardIds(user.id, pageIds)`: one Slick query over `panels`
  (`kind = 'output' AND output_id IS NOT NULL`, `dashboard_id IN pageIds`, DISTINCT), run under
  `ctx.withUserContext(caller)`. It never joins `outputs`.
- HEL-1863 (32b6a5dfc) added `OutputStanding.Predicate` (public object, plain SQL text over aliases `o` Output, `pl`
  pipeline, `d` dashboard) and `OutputStandingOps.liveOutputIds(dashboardId, ids)` (private[pipelines] trait mixed into
  `OutputRepository`), run under `ctx.withSystemContext`, because in the caller's context RLS hides the creator's
  grants (a dashboard owner cannot see another user's grant on a third user's pipeline).
- `PublicPanelListResolver` marks a bound Output panel `removed` exactly when its `output_id` is not in
  `liveOutputIds(dashboardId, boundIds)`; the client's `feedingOutputIds` skips removed panels.
- `panels.output_id -> outputs ON DELETE CASCADE` (V94), so a bound id always has an Output row.
- `DashboardService` already depends on `OutputRepository` (HEL-910 import check).

## Goals / Non-Goals

**Goals:** the list flag equals "the loaded panel list would contain at least one non-removed output panel with an
output id", for owner and named-grantee callers; still exactly one flag statement per page.

**Non-Goals:** client changes; HEL-2003 query-count caps; changing `liveOutputIds` or any HEL-1863 path.

## Decisions

**D1. One page-wide statement beside `liveOutputIds`, sharing the predicate.** Add to `OutputStandingOps` a method
(e.g. `pipelineFedDashboardIds(dashboardIds: Vector[DashboardId]): Future[Set[DashboardId]]`) running one SQL
statement:

```sql
SELECT DISTINCT p.dashboard_id FROM panels p
JOIN dashboards d ON d.id = p.dashboard_id
JOIN outputs o ON o.id = p.output_id
JOIN pipelines pl ON pl.id = o.pipeline_id
WHERE p.dashboard_id = ANY($ids) AND p.kind = 'output' AND p.output_id IS NOT NULL
  AND #${OutputStanding.Predicate}
```

`DashboardService.findAllWithPipelineFedFlag` calls it on `outputRepo` instead of `dashboardRepo`; the old
`DashboardRepository.pipelineFedDashboardIds` is deleted. It has a second caller:
`DashboardSharedListRoutesSpec` (lines ~159-163, HEL-1773 RLS fact (2), asserting a viewer sees `Set(dash)`). That
test is migrated to the new `OutputRepository` method with the `Set(dash)` assertion kept, and its comment ("panels_select
is grant-aware") rewritten, since the statement no longer runs under the caller's RLS; it is not deleted. Empty
page → no statement (as today). Precedent: `DashboardChangesRepository.dataQuery` already runs the same page-wide
`panels JOIN outputs JOIN pipelines JOIN dashboards ... p.dashboard_id = ANY($ids) AND p.kind = 'output' AND
#${OutputStanding.Predicate}` in system context with a text-array bind, which settles the column types. Alternative
rejected: keep the Slick query and
post-filter with `liveOutputIds` per dashboard, which is N extra statements per page (fails AC3). Alternative rejected:
copy the predicate into `DashboardRepository`, which the ticket and the driver forbid; splicing the shared
`OutputStanding.Predicate` constant is reuse.

**D2. System context, admitted ids only.** The statement runs under `ctx.withSystemContext`, exactly like
`liveOutputIds`, for the same reason (creator grants invisible to the caller under RLS). It is safe because its input
is the page of dashboard ids the caller's own list query already admitted (owner, or named grant when
`includeShared`), it returns only a subset of those ids, and it returns no row content. The executor MUST verify that
the set of panels this statement sees for an admitted dashboard equals the set the panel-list route returns to that
caller (`PanelRepository.findAllByDashboardId(..., accessAlreadyGranted = true)`), i.e. that the old user-context
filter was not hiding any panel the panel list shows or vice versa; record the finding in tasks/notes.

**D3. Measurement (AC3).** Count JDBC statements issued by one `GET /api/dashboards` (and `?include=shared` if that
is the param) before and after, on the same fixture, e.g. with a logback `ListAppender` on Slick's statement logger
(`slick.jdbc.JdbcBackend.statement`) at DEBUG for the duration of the request, or an equivalent statement counter
already in the test tree. Count context-setting statements (set_config etc.) too, like for like. Expected: same
count, or a documented, page-size-independent difference (system vs user context wrapper). Save before/after output
as evidence (.txt) and state the numbers in the PR. If the counter can be made a cheap permanent assertion in the
spec, do so; do not build HEL-2003's cap machinery.

**D4. Schema description.** Update `schemas/dashboards/dashboard.schema.json` `hasPipelineFedPanels.description` to
state the live-Output rule (HEL-2002). No shape change. Run the schema-drift check.

**D5. Tests (red first, C12).** Extend `DashboardPipelineFedFlagSpec` (TwoUserRlsApiFixture: NOBYPASSRLS app pool,
which covers the RLS requirement) with: (a) a dashboard whose only output panel's Output was created by a user with
no edit standing (e.g. userB's Output on userB's pipeline bound on userA's dashboard with userB holding no editor
grant, or a revoked editor grant / viewer-only grant) → `false` for the owner; (b) the same dashboard listed by a
named grantee via the shared list → `false`; (c) live + removed on one dashboard → `true`; (d) the existing cases
still pass; (e) live for a named grantee: userA's dashboard with an output panel bound to userA's own Output on
userA's pipeline, shared to userB as a named `viewer` (optionally a third user as `editor`), listed by userB via the
shared list → `true`. Prove parity with the panel-list route in at least one case: the dashboard whose flag is
`false` has every output panel `outputAccess: "removed"` in `GET /api/dashboards/:id/panels`. Mutation checks: drop
the predicate splice (case (a) goes red), and swap system context for user context, which MUST go red on case (e)
(on the NOBYPASSRLS pool a dashboard-only grantee sees 0 `outputs` rows, DashboardSharedListRoutesSpec ~164-174).
If the spec would pass ~400 lines, split it. Old vs new panel set (verified at the design gate): `panels_select` is
`helio_can_access_dashboard(dashboard_id)` (V36, SECURITY DEFINER), so owner and named grantee already saw every
panel of an admitted dashboard; the panel-list route reads every panel in system context; the sets are equal.
Expected D3 outcome: the flag goes from 2 statements (set_config + select under user context) to 1; record
whole-request totals too.

## Risks / Trade-offs

- System context widens what the statement could see; bounded by D2's admitted-id input and boolean-only output.
- Phone layout-shift red via e2e is optional (driver: "if practical"); the server flag red is the required red.

## Planner Notes

- Self-approved: moving the flag query into `OutputStandingOps` (pipelines package) so the predicate's only users
  live together; deleting the dead `DashboardRepository` method.
- Task groups are listed backend-then-tests per the artifact rules, but C12 binds execution order: write and commit
  the red tests (group 3) before the implementation (group 1).
