## Context

`GET /api/audit-events` (`AuditEventRoutes`, HEL-488) is offset-paged; `AuditEventRepository.findPaged` scopes every
query to `actor_user_id = caller` (explicit predicate) inside `ctx.withUserContext(caller)` (RLS, V91 policy
`audit_events_owner`, FOR SELECT) and orders `created_at DESC, id DESC`. The Settings table (`AuditEventTable`,
HEL-2030) sorts the 50 rows of the shown page with `useSortedRows` and shows "Sorted within this page". V91 has one
index useful for the list: `idx_audit_events_actor_created (actor_user_id, created_at)`.

## Goals / Non-Goals

Goals: server-side sort from an allow-list with strict `400` validation; total order on every sort so offset paging
never repeats or drops a row over an unchanged set; unchanged owner scope; UI re-fetches page 1 sorted by the server,
note removed. Non-goals: keyset paging, UI filters, admin reads, localised (non-English) labels.

## Decisions

### D1. Wire contract

Query parameters `sort` and `direction`.

| `sort`      | ORDER BY (before the tiebreak)                              |
| ----------- | ----------------------------------------------------------- |
| `createdAt` | `created_at <dir>`                                                          |
| `action`    | `<action label, D2> COLLATE "C" <dir>`                                      |
| `resource`  | `resource_type COLLATE "C" <dir>, resource_id COLLATE "C" <dir> NULLS LAST` |
| `actor`     | `<actor label, D2> COLLATE "C" <dir>, actor_token_id <dir> NULLS LAST`      |
| `source`    | `source COLLATE "C" <dir>`                                                  |

Then always `created_at DESC, id DESC` (D3). Defaults: absent `sort` = `createdAt`, absent `direction` = `desc` (so a
request with neither is byte-for-byte today's order; `sort=action` alone is `action desc`; the web client always sends
both). Validation is exact-match and case-sensitive. Rejected with `400 ErrorResponse`: an unknown value, an empty value
(`sort=`), a value of different case, and a parameter given more than once (read with
`parameterMultiMap`, so the second value is not silently dropped by Pekko's first-wins `parameters`). The message names
the parameter and the allowed values, e.g. `Invalid sort 'metadata'; allowed: createdAt, action, resource, actor, source`.
Validation runs before any DB call. The allow-list lives in one Scala ADT (`AuditEventSort` with `field` and
`direction`, in `com.helio.infrastructure.persistence.audit`, its own small file) whose `fromQuery` is the only parser;
the route never builds an ORDER BY from raw text, so no injection surface exists (Slick column references only).

### D2. Action and Actor sort by the label the user reads (design-gate round 1, CR1 option a)

HEL-2030's table sorts Action and Actor by their displayed label; a server sort must not regress that, because an
ascending arrow over visibly unordered labels reads as a broken sort. So:

- `action` orders by `CASE action WHEN '<code>' THEN '<label>' ... ELSE action END COLLATE "C"`, i.e. by the label
  `actionLabel()` shows, with an unmapped action falling back to its code exactly as the client does.
- `actor` orders by the `actorLabel()` text: `CASE source WHEN 'ui' THEN 'You (browser)' WHEN 'pat' THEN 'You (API token)'
  WHEN 'system' THEN 'System' WHEN 'mcp' THEN 'You (mcp)' ELSE source END COLLATE "C"`, then `actor_token_id` (NULLS
  LAST), matching HEL-2030's composite actor key. Ascending: "System", "You (API token)", "You (browser)", "You (mcp)".
- `source` orders by the raw `source` value shown in the Source column: `mcp`, `pat`, `system`, `ui`. So Actor and
  Source are different orders (Actor puts `system` first, Source puts `mcp`/`pat` first).
- `resource` orders by `resource_type COLLATE "C"`, then `resource_id COLLATE "C"` NULLS LAST, which is the order of
  the "type (id)" text the column shows, type first.

One source of truth for the label maps, pinned by a seam (the repo's `AskSeamSpec` pattern): the Scala map
(`AuditEventLabels`, next to `AuditEventSort`) is the server copy; a backend test asserts it equals
`shared-test-fixtures/audit-sort/labels.json` (action labels and actor labels), and a frontend test asserts
`ACTION_LABELS` and `actorLabel()` for every source equal the same fixture. Adding an action label on one side only
turns one of the two tests red. Label text is built into the SQL as bound literals via Slick's `Case.If ... Then`
(never string-concatenated SQL).

Collation: every text sort key uses `COLLATE "C"` (byte order), so the order is the same on local, CI and Cloud SQL
regardless of the database default. Consequence, stated: an unmapped lowercase code sorts after every capitalised
label in ascending order. The client renders rows in server order and does no client-side re-sort. Slick has no
`COLLATE` operator: a small `SimpleExpression` wrapper appends the constant fragment `COLLATE "C"` (a constant, never
caller input); it is applied only to TEXT expressions, never to the uuid `actor_token_id`. Visible change from
HEL-2030, accepted: within one actor label, rows with no token sort LAST in both directions (`NULLS LAST`), where the
client key placed them first in ascending order.

### D2a. DESIGN.md is amended in this change

DESIGN.md's binding "List/overview default ordering and column sorting (HEL-1022)" section says sorting never
re-fetches or adds a query param. This change amends that section only (C16: nothing else in DESIGN.md): a
server-paged table may sort on the server, with `AuditEventTable` as the first instance (a controlled `SortableTable`
whose `sortState` is the requested server sort; a header click re-fetches page 1; no `useSortedRows`). The same
paragraph's stale "never overflows (`AuditEventTable`)" example is corrected (it scrolls since HEL-2030).

### D3. Offset paging kept; total order makes boundaries exact

Keyset paging would change the `offset`/`total` contract the pager and `PagedResult` rely on and buys nothing for a
static set. Offset paging is exact iff the ORDER BY is a total order and the set does not change between requests. Every
sort ends with `id DESC` (`id` is the primary key, unique, non-null), so the ordering is total; nullable columns get an
explicit `NULLS LAST` in both directions so null placement is fixed rather than direction-dependent. Proof obligation
(tests, not prose): for each of the 10 sort/direction pairs, over a fixture of at least 25 events with deliberate ties
(shared action, shared source, shared `created_at`, null `resource_id`/`actor_token_id`), paging with `limit=3`
concatenated equals one request with `limit=100`, has no duplicates, and its size equals `total`. A mutation that drops
the tiebreak must turn the test red.

Residual, stated: an event appended between two page requests shifts offsets (a row can repeat or be skipped across
that boundary). This is the pre-existing property of the offset contract under the default sort too, and the table is
append-only (no updates or deletes can reorder it). Not changed here.

### D4. Tenancy under every sort

`findPaged` keeps the explicit `actor_user_id = caller` predicate and the `withUserContext` RLS context; sort only
appends ORDER BY terms. Re-proved by a new spec on the non-BYPASSRLS harness (the existing
`AuditEventRepositorySpec` harness pattern; new file because that spec is 367 lines): two users plus NULL-actor system
rows; for every sort/direction pair, user A sees exactly A's rows and the same `total` as the default sort; with the
explicit predicate removed by mutation, RLS still yields only A's rows (fail-closed backstop).

### D5. Index decision is measured, not assumed

Executor measures `EXPLAIN (ANALYZE, BUFFERS)` of the real generated SQL for each sort on a lane-private DB with a
realistic shape (one user with 50,000 events plus 200,000 other-user rows; report counts). Expectation: the actor
filter uses `idx_audit_events_actor_created` and a top-N sort of one user's rows is cheap at this size; add a migration
only if a sort exceeds ~50 ms or reads all rows of other users. If one is added: check the highest V on `origin/main`
immediately before writing it and again immediately before merge (HEL-2035/HEL-2029 run in parallel). Measurements go
in `measurements.md` in this change.

### D6. Schema and seam

New `schemas/audit/audit-events-list-query.schema.json` describes the query parameters (`offset`, `limit`, filters,
`sort` enum, `direction` enum). Seam fixture `shared-test-fixtures/audit-sort/sort-options.json` lists the allowed sort
and direction values plus the default. Backend test asserts `AuditEventSort`'s allow-list equals the fixture AND the
schema enums; frontend test asserts the client's sort key type/constants equal the fixture and that the service sends
exactly those parameter names; a backend route test asserts each fixture value is accepted (200) and that values
outside it are 400.

`check:schemas` (`scripts/check-schema-drift/case-classes.mjs`) requires each schema's `title` to name a case class
under `api/protocols` or sit in its `SKIP` set. The query is read from raw `parameterMultiMap` (D1), not a JSON body,
so there is no case class to diff against: the schema's title `AuditEventsListQuery` goes in `SKIP` with a comment
naming the D6 seam test (allow-list == fixture == schema enums) as the check that replaces the case-class diff, the
same pattern as the existing raw-JSON SKIP entries.

### D7. Client

- `auditEventService.fetchAuditEvents` takes an optional `{ sort, direction }` and sends both as query params.
- `auditEventsSlice` stores `sort` (`{ key, direction }`, default `createdAt`/`desc`); the thunk takes
  `{ offset, limit, sort }`; fulfilled/rejected are ignored unless `action.meta.requestId` is the latest pending request
  (rapid header clicks or a slow page response can never overwrite a newer result). The guard's state (latest pending requestId and
  `requested`) lives inside the `auditEvents` slice state, never a module variable, so the sign-out reset clears it.
  The guard is strict: an action
  is applied only when its `requestId` equals the recorded latest pending id; when none is recorded (initial state, or
  after `clearAuth` resets the slice on sign-out) every fulfilled/rejected action is dropped, so user A's late
  response can never populate user B's slice. `signOutReset.slices.test.ts` seeds `auditEvents` with a `pending`
  action (or a pending/fulfilled pair under one requestId) instead of a bare `fulfilled`; the guard and that test's
  "seed landed" assertion are not loosened. Plus a slice test: `pending(A)` -> `clearAuth` -> `fulfilled(A)` leaves the
  initial state. `ACTION_LABELS` is exported for the fixture test.
- `AuditEventTable` becomes controlled: props `events`, `sortState`, `onSort`; it renders rows in given order; the
  `morePages` prop, the client sort (`useSortedRows`) and the note are removed. Toggle rule kept from `useSortedRows`:
  a new column starts `asc`, the same column flips.
- `AuditHistorySection` dispatches page 1 with the new sort on header click, and keeps the slice's sort on
  Previous/Next/Retry. Busy marking unchanged.
- (i) Mount: the section's mount fetch requests page 1 with the slice's CURRENT sort (sort state lives in Redux and
  survives leaving Settings), so the header arrow and the rows always agree on return.
- (ii) The slice records the requested `{ offset, sort }` at `pending` (`requested`), alongside the fulfilled `offset`
  and `sort` of the rows on screen. Retry re-sends `requested` exactly, so a sort that failed from page 3 retries
  page 1 under the new sort, never offset 100.
- (iii) The header indicator follows the REQUESTED sort from the moment of the click (immediate feedback), while the
  current rows stay on screen marked busy (`aria-busy`) until the sorted page arrives; on failure the error state shows
  and Retry re-sends the requested sort. Each of (i)-(iii) has its own test (task 1.6).

## Risks / Trade-offs

- Two copies of the label maps (Scala, TS) pinned by one fixture (D2); the seam makes drift a red test, not a silent
  mis-sort. A label-based ORDER BY cannot use an index; D5 measures whether that matters at realistic sizes.
- Offset paging across concurrent appends (D3 residual); unchanged from today.

## Migration Plan

No data migration unless D5 measures a need. Old clients send no `sort` and get today's order.
