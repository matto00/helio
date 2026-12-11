## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 76649ba9f596f1ae7cbd8ecb9b65c6c6af0dcb2c (planning artifacts untracked in the worktree).

### What I verified (with evidence)

- Spawn guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=feature/audit-list-server-sort/HEL-2047`.
- Read ticket.md, proposal.md, design.md, tasks.md, specs/audit-query-api/spec.md, specs/audit-events-ui/spec.md.
- design.md Context claims, checked against the tree:
  - `AuditEventRepository.findPaged` (backend/src/main/scala/com/helio/infrastructure/persistence/audit/AuditEventRepository.scala)
    has an explicit `actor_user_id = callerUuid` filter, runs in `ctx.withUserContext(callerUserId.value)`, and sorts
    `(t.createdAt.desc, t.id.desc)`. TRUE.
  - V91 (`V91__audit_events.sql`): `id UUID PRIMARY KEY DEFAULT gen_random_uuid()`, `resource_id`/`actor_token_id`
    nullable, `action`/`resource_type`/`source` NOT NULL, `source` CHECK in (ui, pat, mcp, system), policy
    `audit_events_owner FOR SELECT USING (actor_user_id = current_setting(...))`, index
    `idx_audit_events_actor_created (actor_user_id, created_at)`. TRUE. So `id DESC` is a valid total-order tiebreak
    and NULLS LAST is only needed on `resource_id`/`actor_token_id`, as D1 says.
  - Route is `backend/.../api/routes/audit/AuditEventRoutes.scala` (uses `parameters(...)`, first-wins), 400s on bad
    `source`/`from`/`to`. `parameterMultiMap` is not used anywhere yet; it is a standard Pekko directive. TRUE.
  - `Page.MaxLimit = 500` (domain/model/pagination.scala), so D3's `limit=100` reference request is not clamped.
  - `AuditEventTable.tsx` uses `useSortedRows` + `SortableTable` with keys action/resource/actor/source/createdAt and
    the "Sorted within this page" note gated on `morePages`. `AuditEventRepositorySpec` (367 lines) runs on the
    non-BYPASSRLS `helio_app_test` harness; `AuditEventRoutesSpec` is 222 lines. TRUE.
  - Highest migration on the branch base: V157. No migration planned unless D5 measures one.
- AC coverage: AC1 (allow-list, 400 never ignored) -> D1, tasks 1.2/2.1/2.2; AC2 (stable paging, id tiebreak,
  schema + seam) -> D3/D6, tasks 1.3/1.5/2.4; AC3 (page-1 re-fetch, note removed) -> D7, tasks 1.6/3.x/4.2. Every
  AC is covered; no scope drift beyond the driver brief.
- Spec deltas: MODIFIED `Pagination` header matches `openspec/specs/audit-query-api/spec.md` and carries all three
  existing scenarios; REMOVED `Audit history is paged and says what a sort covers` matches the live header.
- Schema-drift mechanics: `scripts/check-schema-drift/case-classes.mjs` requires every `*.schema.json` to have a
  `title` that names a case class in JsonProtocols/api/protocols, or a SKIP entry; otherwise the hook fails.
- Label maps: `frontend/src/features/audit/ui/actionLabels.ts`, `actorLabel.ts`.

### Verdict: REFUTE

### Change Requests

1. **D2 settles a user-visible product question unilaterally and regresses HEL-2030's behaviour.** Today the Action
   and Actor columns sort by the label the user reads. Under D2, "Action, ascending" shows, in order: "Signed in",
   "Signed in (MFA challenge)", "Failed sign-in attempt", "Signed out", "Regenerated MFA backup codes", "Disabled
   two-factor authentication", "Enabled two-factor authentication", "Registered account", "Created dashboard", ...
   (code order `auth.login` < `auth.login.challenged` < `auth.login.failed` < `auth.logout` < `auth.mfa.*` <
   `auth.register` < `dashboard.*`). "Actor, ascending" shows "You (mcp)", "You (API token)", "System", "You
   (browser)". An ascending arrow over values that are visibly not in order reads as a broken sort. The only mitigation
   in the plan is a source comment, which the user never sees. Revise design.md D2 (and the UI spec delta) to do one of
   the following:
   (a) Sort by label on the server, with one source of truth for the label map: for example a JSON map that both
       `actionLabels.ts` and the Scala ORDER BY (`CASE action WHEN ... ELSE action END`) read, pinned by a seam test.
       An unmapped action falls back to its code, as it does in the client.
   (b) Keep code order, but only with an owner ruling. The orchestrator raises it as an escalation and records the
       answer in design.md. Code order is a product call: grouping by domain may be what the owner wants, but the
       planner cannot decide it alone.
   Whichever is chosen, state the order of Actor against Source. Under D2 those two sorts are the same except for the
   token tiebreak.

2. **The schema plan does not say how `check:schemas` will pass.** Task 2.4 says "schema-drift check passes". But
   `schemas/audit/audit-events-list-query.schema.json` must have a `title`, and that title must name a case class
   under `api/protocols`. No such class exists, because the route reads raw `parameters` and D1 puts `AuditEventSort`
   in `infrastructure.persistence.audit`. The only other route is a SKIP entry in
   `scripts/check-schema-drift/case-classes.mjs`. Add a sentence to D6 that picks one:
   - a query case class in `api/protocols/audit` whose fields match the schema properties, or
   - a SKIP entry that cites the D6 seam test as the check that replaces it.
   Do not leave this to be found when the hook fails.

3. **D7 does not say which sort the mount fetch uses, or which offset Retry uses after a failed sort.** The plan keeps
   `sort` in the slice. `AuditHistorySection`'s mount effect currently dispatches `{ offset: 0, limit }` with no sort.
   After the user leaves Settings and comes back, the plan can be read two ways: re-fetch with the slice's sort, or with
   the default. Under one reading the header arrow shows "Action ↑" while the rows are newest-first. Separately,
   Retry calls `goTo(offset)`, and `offset` is the last *fulfilled* page. A sort that fails from page 3 would retry
   offset 100 under the new sort instead of page 1. Specify:
   - (i) whether mount reuses the slice's sort or resets it to default;
   - (ii) that the slice records the requested offset and sort at `pending`, and Retry re-sends that request;
   - (iii) whether the header's sort indicator follows the requested sort or the sort of the rows on screen while a
     request is in flight.
   Add a test for each to task 1.6.

### Non-blocking notes

- Collation: the server orders text under the database's default collation. With en_US that ignores punctuation at the
  first level, and it may differ between local, CI and Cloud SQL. The client used `localeCompare` with base
  sensitivity. The D3 page-concatenation test cannot be affected by this, because both requests run on the same DB.
  But any test that asserts an exact order ("the smallest actions"), and the label sort if CR1(a) is chosen, should
  either pin `COLLATE "C"` or only use values whose order is the same under every collation.
- Task 4.2 says "seed >50 events for a fresh user" without saying how. Audit rows are written only through the
  privileged pool, so the e2e test has to generate them with real API actions, such as 51 dashboard creates. Name the
  method, and the cleanup by exact id, in the task.
- D3's tie fixtures need explicit `created_at` values, which `AuditEventRepository.append` cannot set
  (`NewAuditEvent` has no timestamp). The spec will need a direct insert on the privileged pool with a fixed
  `created_at`. Worth one line in task 1.3.
