## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 76649ba9f596f1ae7cbd8ecb9b65c6c6af0dcb2c. The planning artifacts are untracked in the worktree.

### What I verified (with evidence)

- Spawn guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/audit-list-server-sort/HEL-2047`.
- I read the current ticket.md, proposal.md, design.md, tasks.md, both spec deltas, and skeptic-design-1.md.

**Round-1 change requests: are they resolved?**

- **CR1 (label order): resolved.** D2 takes option (a).
  - Action sorts by `CASE action WHEN code THEN label ... ELSE action END COLLATE "C"`. An unmapped action falls back to its code, as `actionLabel()` does (`frontend/src/features/audit/ui/actionLabels.ts`).
  - Actor sorts by the `actorLabel()` text. I checked `actorLabel.ts`: `ui`→"You (browser)", `pat`→"You (API token)", `system`→"System", `mcp`→`You (${source})` = "You (mcp)". These match D2's CASE.
  - Byte order of the ascending claims holds. Actor: 'S'(0x53) < 'Y'(0x59), then 'A' < 'b' < 'm' gives "System" < "You (API token)" < "You (browser)" < "You (mcp)". Source: mcp < pat < system < ui. Task 1.2's "Created dashboard" before "Signed in" also holds.
  - Actor and Source are now stated as different orders.
  - One source of truth is pinned: `shared-test-fixtures/audit-sort/labels.json`, with a backend test (`AuditEventLabels` == fixture) and a frontend test (`ACTION_LABELS`/`actorLabel()` == fixture). These are tasks 1.1 and 1.5–1.6.
- **CR2 (`check:schemas`): resolved.** In `scripts/check-schema-drift/case-classes.mjs`, the check fails on a missing `title` and skips any title in `SKIP` (`if (SKIP.has(title)) continue;`). D6 and task 2.4 add the title `AuditEventsListQuery` to `SKIP`, with a comment naming the seam test as its replacement. This matches the existing raw-JSON entries (`UpdateShellPreferencesRequest`, `MoveDashboardFolderRequest`). `check-schema-drift.mjs` runs no other check that a query schema could trip.
- **CR3 (mount, Retry, indicator): resolved.** D7 now specifies each case, and the UI delta has a scenario for each:
  - (i) The mount fetch uses the slice's current sort.
  - (ii) `requested {offset, sort}` is recorded at `pending`, and Retry re-sends it.
  - (iii) The header shows the requested sort while the old rows stay on screen with `aria-busy`.
  - Task 1.6 has one test for each. This fits today's code: `AuditHistorySection.tsx` retries with `goTo(offset)`, using the fulfilled offset, and its mount effect dispatches `{offset:0, limit}`.
- **Round-1 non-blocking notes: folded in.** C17 and D2 cover collation and the tie fixtures inserted on the privileged pool. Task 4.2 now says how events are generated (API actions) and how cleanup works (exact-id `buildUserDeleteSql`).

**Checks against live code**

- V91: `resource_id TEXT NULL`, `actor_token_id UUID NULL`, `action`/`resource_type`/`source` TEXT NOT NULL, `id UUID PRIMARY KEY`.
  - `COLLATE "C"` is planned only on TEXT columns. Postgres refuses COLLATE on uuid, and D1 correctly leaves `actor_token_id` without it.
  - Index `idx_audit_events_actor_created (actor_user_id, created_at)` exists.
- `AuditEventRepository.findPaged`:
  - It has the explicit `actor_user_id = callerUuid` filter and runs inside `withUserContext`.
  - It sorts `(createdAt.desc, id.desc)`.
  - It uses Slick lifted queries. ORDER BY terms can be appended without touching the scope.
- `AuditEventRoutes` uses `parameters(...)`, which keeps only the first value. D1's switch to `parameterMultiMap` for `sort`/`direction` is needed to reject a repeated parameter.
- Total order:
  - Every sort ends `created_at DESC, id DESC`, and `id` is unique and non-null.
  - `sort=createdAt&direction=asc` becomes `created_at ASC, created_at DESC, id DESC`. Ties on `created_at` are then broken by id, so the order is still total.
  - The default (no params) gives today's order.
- AC trace:
  - AC1 (allow-list, 400 never ignored): D1, tasks 1.2/2.1/2.2.
  - AC2 (stable paging, id tiebreak, schema and seam): D3/D6, tasks 1.3/1.5/2.4.
  - AC3 (page-1 re-fetch, note removed): D7, tasks 1.6/3.x/4.2.
  - Driver brief: RLS is covered by D4/1.4, EXPLAIN by D5/2.5, both themes at 1280/390 px by 4.3, and C16 avoidance is recorded.
- Spec deltas:
  - The MODIFIED `Pagination` keeps all three scenarios from main (`openspec/specs/audit-query-api/spec.md`) and adds one.
  - The REMOVED header matches main's `Audit history is paged and says what a sort covers` exactly.
  - The ADDED UI requirement keeps the caption, pager and busy-row behaviour from the removed one.

**Where the plan does not line up with the live code**

1. `DESIGN.md` (binding for `frontend/**`), section "List/overview default ordering and column sorting (HEL-1022)", says list tables sort with `useSortedRows`: "Sorting itself never re-fetches or adds a query param — it re-orders what's already on screen."
   - This change makes `AuditEventTable` a controlled `SortableTable` that re-fetches with `sort`/`direction`, which is the opposite.
   - No task or Impact line amends DESIGN.md.
2. `frontend/src/shared/session/signOutReset.slices.test.ts` will break, and the plan does not list it.
   - Its `SEEDS.auditEvents` dispatches a bare `fetchAuditEvents.fulfilled(payload, "req-1")` with no prior `pending` and a `void` arg.
   - The test then asserts `expect(slice(key)).not.toEqual(initialSnapshot[key]); // the seed really landed`.
   - D7's guard ("fulfilled/rejected are ignored unless `action.meta.requestId` is the latest pending request") will drop that seed, so the assertion goes red.
   - The new required thunk arg `{offset, limit, sort}` will also fail typecheck on the 2-arg `fulfilled(...)` call.
   - Neither tasks.md nor the Impact list names this file. The plan also does not say whether the guard accepts a response when no request is recorded (the state after `clearAuth`). That choice decides whether a user's late in-flight audit response can land in the next user's state.

### Verdict: REFUTE

### Change Requests

1. **Amend DESIGN.md in this change.**
   - Add a task, and a line in proposal.md Impact, to update DESIGN.md's HEL-1022 "List/overview default ordering and column sorting" section. The update sanctions server-side sorting for a server-paged table. Name `AuditEventTable` as the first instance: a controlled `SortableTable` whose `sortState` is the requested server sort, a header click re-fetches page 1, and `useSortedRows` is not used.
   - Without this, the shipped table contradicts the binding standard's "Sorting itself never re-fetches or adds a query param". The final gate would then have to REFUTE it as off-pattern.
   - Keep the amendment to that section only (C16: HEL-2035 may touch list-page prose, so keep the edit narrow).
2. **Say what the latest-request guard does with no request recorded, and plan the sign-out reset test.**
   - In D7, state that the guard is strict: a fulfilled or rejected action is applied only when its `requestId` equals the recorded latest pending id. This includes the state after `clearAuth`, where none is recorded, so user A's late response cannot populate user B's slice.
   - Add `frontend/src/shared/session/signOutReset.slices.test.ts` to task 3.1 (and Impact). Its `auditEvents` seed should become a `pending` action, which records `requested` and `status: "loading"` and so moves off the initial state, or a pending→fulfilled pair under one requestId. The test's "the seed really landed" assertion stays as it is.
   - Optionally add a slice test: `pending(A)` → `clearAuth` → `fulfilled(A)` leaves the slice at its initial state.
   - This rules out the two tempting fixes that would hide the break: loosening the guard, or weakening the reset test.

### Non-blocking notes

- Slick has no `COLLATE` operator. The executor needs a small `SimpleExpression` wrapper that appends the constant `COLLATE "C"`. That stays consistent with D1's "no raw text into ORDER BY", because the fragment is a constant and not caller input. Also, `AuditEventRepository`'s companion puts an implicit `jsonbStringType: BaseColumnType[String]` in scope. String literals in `Case.If(...).Then("label")` will pick it up. It is an identity mapping, so the behaviour is the same, but it is worth knowing when reading generated SQL.
- `ACTION_LABELS` is a module-private `const` today. Task 1.6's fixture test needs it exported, or tested only through `actionLabel()` over every fixture key.
- Actor ties inside one source: HEL-2030's client key (`label + " " + tokenId`) placed rows with a null token FIRST in ascending order. D1's `actor_token_id NULLS LAST` places them last in both directions. This is harmless and consistent, but it is a small visible change from HEL-2030. A one-line mention in D2 would stop a reviewer reading it as a bug.
- DESIGN.md's same section already calls `AuditEventTable` a table "that never overflows". That has been stale since HEL-2030 made it scroll. It can be fixed in the CR1 edit, since that edit touches the same paragraph.
