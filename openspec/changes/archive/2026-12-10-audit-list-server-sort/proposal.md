## Why

The Settings audit history is paged by the server (newest first, 50 per page), but its column sort (HEL-2030) reorders
only the page on screen, so "sort by Action" never shows the user their events across all pages in action order. The
server must sort before it pages.

## What Changes

- `GET /api/audit-events` accepts optional `sort` (`createdAt | action | resource | actor | source`) and `direction`
  (`asc | desc`) query parameters. Absent means today's order (`createdAt`, `desc`). Any other value, an empty value or
  a repeated parameter is a `400` naming the parameter and the allowed values; never ignored, never coerced.
- Every sort ends in a total order (fixed `created_at DESC, id DESC` tiebreak after the sort columns), so offset paging
  never repeats or drops a row at a page boundary over an unchanged set.
- Owner scope (explicit `actor_user_id` predicate plus RLS) is unchanged under every sort.
- A JSON Schema for the list query parameters and a shared fixture seam pin the allow-list on both sides.
- The Settings audit table stops sorting rows on the client: a header click re-fetches page 1 sorted by the server,
  Previous/Next keep the sort, and the "Sorted within this page" note is removed.

## Capabilities

### New Capabilities

### Modified Capabilities

- `audit-query-api`: pagination ordering becomes caller-selectable from an allow-list, validated with `400`.
- `audit-events-ui`: a column sort is applied by the server across all pages; the page-local note is removed.

## Non-goals

- Keyset/cursor paging (the offset/`total` contract stays; see design.md D3).
- Localised labels (Action/Actor sort by the English label the UI shows, design.md D2).
- Filter controls in the UI, admin/cross-user reads, any change to what rows a caller can see.

## Impact

- Backend: `AuditEventRoutes`, `AuditEventRepository.findPaged`, a new sort ADT; tests incl. an RLS harness spec.
- Schema: new `schemas/audit/audit-events-list-query.schema.json`; fixture `shared-test-fixtures/audit-sort/`.
- Frontend: `auditEventService`, `auditEventsSlice`, `AuditEventTable`, `AuditHistorySection`, `actionLabels.ts`
  (export) and their tests, `shared/session/signOutReset.slices.test.ts` (seed); e2e.
- Docs: DESIGN.md "List/overview default ordering and column sorting (HEL-1022)" section only (server sort for a
  server-paged table).
- Migration only if EXPLAIN measurement shows a sort needs an index (design.md D5).
