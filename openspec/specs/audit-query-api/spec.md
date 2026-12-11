# audit-query-api Specification

## Purpose
Provides an authenticated, strictly owner-scoped, paginated and filterable read endpoint over the append-only `audit_events` store, so a caller can review the security-relevant actions recorded against their own account.

## Requirements

### Requirement: Owner-scoped audit event listing
The system SHALL expose `GET /api/audit-events` in the authenticated route tree. The response SHALL contain only audit events whose `actor_user_id` equals the authenticated caller's user id. The system SHALL NOT accept any request parameter that widens visibility to another user's events, and SHALL enforce this scoping via the database RLS owner policy (row-level security applied with the caller's own id as the session context), not solely in application code.

#### Scenario: Caller sees only their own events
- **WHEN** an authenticated user with existing audit events calls `GET /api/audit-events`
- **THEN** every returned event's actor is the calling user

#### Scenario: Another user's events are never returned
- **GIVEN** two authenticated users, each with their own audit events
- **WHEN** user A calls `GET /api/audit-events`
- **THEN** none of user B's events appear in the response, regardless of any filter parameter supplied

#### Scenario: Unauthenticated request is rejected
- **WHEN** a request to `GET /api/audit-events` carries no valid session or PAT credential
- **THEN** the system responds with 401 Unauthorized and no audit rows are returned

### Requirement: Pagination
The system SHALL paginate results using the existing `offset`/`limit` convention (`Page`/`PagedResult`), including the existing maximum-limit clamp, and SHALL report the total matching row count. Results SHALL be ordered by the requested sort (see "Caller-selected sort"), defaulting to creation time descending, and every sort SHALL end in a deterministic tiebreak on `created_at DESC, id DESC`, so that no page boundary can skip or duplicate a row over an unchanged set of events, including when multiple events share a sort value or a timestamp.

#### Scenario: Stable ordering across pages
- **WHEN** two or more of the caller's events share an identical `created_at` timestamp
- **THEN** repeated requests with the same filters return those events in the same relative order across pages, with no row omitted or duplicated between consecutive pages

#### Scenario: Stable ordering across pages under a non-default sort
- **WHEN** a caller pages through all of their events with `sort=action` (or any other allowed sort and direction) and many events share the same action
- **THEN** the concatenated pages contain every one of the caller's events exactly once, in the same order as a single request with a limit covering them all

#### Scenario: Default page size applies
- **WHEN** a caller requests `GET /api/audit-events` with no `offset`/`limit` supplied
- **THEN** the system applies the existing default page size and returns a `PagedResult` envelope

#### Scenario: Limit is clamped
- **WHEN** a caller requests a `limit` above the existing maximum
- **THEN** the system clamps to the existing maximum rather than erroring

### Requirement: Optional filters
The system SHALL support optional `resourceType`, `resourceId`, `action`, `source`, and time-range (`from`/`to`) query parameters, applied in addition to (never instead of) the owner scope. Omitted filters SHALL impose no additional restriction.

#### Scenario: Filtering by resource
- **WHEN** a caller supplies `resourceType` and `resourceId`
- **THEN** only the caller's own events matching that resource are returned

#### Scenario: Filtering by time range
- **WHEN** a caller supplies `from` and/or `to`
- **THEN** only the caller's own events with `created_at` inside the supplied range are returned

#### Scenario: Invalid filter value is rejected, not silently ignored
- **WHEN** a caller supplies a malformed `from`/`to` timestamp or an unrecognized `source` value
- **THEN** the system responds with 400 Bad Request describing the invalid parameter

### Requirement: Caller-selected sort
`GET /api/audit-events` SHALL accept optional `sort` and `direction` query parameters. `sort` SHALL be one of `createdAt`, `action`, `resource`, `actor`, `source`; `direction` SHALL be `asc` or `desc`. An absent `sort` SHALL mean `createdAt` and an absent `direction` SHALL mean `desc`. Any other value (including a different case, an empty value, or a parameter supplied more than once) SHALL be rejected with `400 Bad Request` naming the parameter and its allowed values; it SHALL never be ignored or coerced. `action` SHALL order by the human-readable action label the web client shows (an unmapped action by its code), `actor` by the actor label the web client shows then token id, `source` by the stored source value, and `resource` by resource type then resource id, with absent values last in both directions and text compared in byte order (collation "C") so the order is the same in every environment. Sorting SHALL never change which events a caller can see: the owner scope applies unchanged under every sort and direction.

#### Scenario: Sorting by action across all pages
- **WHEN** a caller requests `sort=action&direction=asc&offset=0&limit=50` while holding more than 50 events
- **THEN** the first page holds the caller's events whose action labels sort first across ALL their events, not only the newest 50

#### Scenario: Unknown sort field is rejected
- **WHEN** a caller supplies `sort=metadata` (or `sort=`, `sort=Action`, or `sort` twice)
- **THEN** the system responds with 400 Bad Request naming `sort` and the allowed values, and returns no events

#### Scenario: Unknown direction is rejected
- **WHEN** a caller supplies `direction=descending` (or `direction=`, or `direction` twice)
- **THEN** the system responds with 400 Bad Request naming `direction` and the allowed values

#### Scenario: Sorting never widens visibility
- **WHEN** two users each hold audit events and system events with no actor exist, and one user requests any allowed sort and direction
- **THEN** only that user's own events are returned, with the same `total` as the default sort
