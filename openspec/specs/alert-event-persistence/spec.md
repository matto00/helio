# alert-event-persistence Specification

## Purpose
Durable, owner-scoped storage of alert events — the `alert_events` Flyway schema, RLS owner
scoping, and repository access patterns (owner-scoped and privileged) that the alert evaluation
engine and delivery pipeline build on.

## Requirements

### Requirement: alert_events schema and migration
The system SHALL provide a Flyway migration creating an `alert_events` table with columns
for `id`, `alert_rule_id` (FK -> `alert_rules(id)` `ON DELETE CASCADE`), `owner_id` (FK ->
`users(id)`), `target_output_id` (FK -> `outputs(id)` `ON DELETE CASCADE`), `value` (jsonb),
`pipeline_run_id` (nullable text), `severity`, `state` (`CHECK` constrained to
`firing`/`resolved`/`acknowledged`/`snoozed`), `first_fired_at`, `last_evaluated_at`,
`resolved_at` (nullable), `acknowledged_at` (nullable), and `snoozed_until` (nullable), plus an
index on `(alert_rule_id, state)`. The prior `target_data_type_id` column no longer exists.

#### Scenario: Migration retargets the column
- **WHEN** the outputs-model migration runs against a database with existing `alert_events` rows
- **THEN** every event's `target_output_id` resolves to the same Output its parent rule now
  targets, and the `target_data_type_id` column no longer exists

#### Scenario: Deleting a rule cascades its events
- **WHEN** an `alert_rules` row is deleted and `alert_events` rows reference it
- **THEN** those `alert_events` rows are deleted as well

#### Scenario: Migration creates the table
- **WHEN** Flyway applies the alert-events migration to a fresh database
- **THEN** an `alert_events` table exists with the specified columns and the
  `(alert_rule_id, state)` index

### Requirement: RLS owner scoping on alert_events
The `alert_events` table SHALL have `ROW LEVEL SECURITY` and `FORCE ROW LEVEL SECURITY` enabled,
with a single `alert_events_owner` USING policy restricting access to rows whose `owner_id`
matches `current_setting('app.current_user_id')::uuid`, consistent with the direct-owner pattern
used for `alert_rules`.

#### Scenario: Owner can read their own event
- **WHEN** a query runs inside `withUserContext(ownerId)` for an event owned by `ownerId`
- **THEN** the event is returned

#### Scenario: Non-owner cannot read another user's event
- **WHEN** a query runs inside `withUserContext(otherUserId)` for an event owned by a different
  user
- **THEN** the event is not returned (empty result, not an error)

### Requirement: Owner-scoped repository operations
`AlertEventRepository` SHALL expose owner-scoped `findAll(ownerId, stateFilter?)`,
`findByIdOwned(id, user)`, and `applyTransition(id, action, user)` operations running through
`withUserContext`, subject to RLS.

#### Scenario: findByIdOwned excludes non-owned rows
- **WHEN** `findByIdOwned(eventOwnedByUserB, userA)` is called
- **THEN** the result is empty/not found, not the other user's event

#### Scenario: findAll filters by state
- **WHEN** `findAll(ownerId, Some("firing"))` is called and the owner has events in multiple states
- **THEN** only events matching the filter (including expired-snooze events treated as firing) are
  returned

### Requirement: Privileged internal upsert for the evaluation engine
`AlertEventRepository` SHALL expose `findActiveByRule(ruleId)` and `upsertFiringInternal(ruleId,
ownerId, targetOutputId, value, pipelineRunId, severity)` running through `withSystemContext`
(RLS bypass), implementing the de-duplication contract for a background/system-context caller with
no request user. When an active row exists, `upsertFiringInternal` SHALL route the update through
`AlertEventStateMachine.transition(existing, ReFire(value, severity, pipelineRunId))` uniformly —
never a raw field update — so the resulting `state`/timestamp behavior is exactly what the
`alert-event-state-machine` capability's `ReFire` requirement defines, covering all three
reachable active states (`firing`, `acknowledged`, `snoozed`).

#### Scenario: No active event — creates a new firing event
- **WHEN** `upsertFiringInternal` is called for a rule with no active (non-resolved) event
- **THEN** a new `AlertEvent` row is inserted with `state = firing`, `firstFiredAt =
  lastEvaluatedAt = now`, and `acknowledgedAt`/`resolvedAt`/`snoozedUntil` all absent

#### Scenario: Active firing event — updates in place
- **WHEN** `upsertFiringInternal` is called for a rule that already has an active `firing` event
- **THEN** the existing row's `value`, `severity`, and `last_evaluated_at` are updated and no new
  row is created

#### Scenario: Active acknowledged event — updates in place
- **WHEN** `upsertFiringInternal` is called for a rule whose active event is `acknowledged`
- **THEN** the existing row's `value`, `severity`, and `last_evaluated_at` are updated, `state`
  remains `acknowledged`, `acknowledged_at` is unchanged, and no new row is created

#### Scenario: Active snoozed event, not yet expired — updates in place
- **WHEN** `upsertFiringInternal` is called for a rule whose active event is `snoozed` with
  `snoozed_until` still in the future
- **THEN** the existing row's `value`, `severity`, and `last_evaluated_at` are updated, `state`
  remains `snoozed`, `snoozed_until` is unchanged, and no new row is created

#### Scenario: Active snoozed event past expiry — flips to firing
- **WHEN** `upsertFiringInternal` is called for a rule whose active event is `snoozed` with
  `snoozed_until` in the past
- **THEN** the existing row transitions to `state = firing`, `snoozed_until` is cleared, and
  `last_evaluated_at`/`value`/`severity` are updated

### Requirement: Privileged internal resolve for the evaluation engine
`AlertEventRepository` SHALL expose `resolveInternal(ruleId: AlertRuleId): Future[Option[
AlertEvent]]` running through `withSystemContext` (RLS bypass), for a background/system-context
caller with no request user. It SHALL look up the active (non-resolved) event for `ruleId` via
`findActiveByRule`, which returns rows in state `firing`, `acknowledged`, or `snoozed` (only
`resolved` rows are excluded). If the active event's state is `firing` or `acknowledged`, it
SHALL route the update through `AlertEventStateMachine.transition(existing,
AlertEventAction.Resolve)` — never a raw field update — and persist the result, returning
`Some(resolved)`. If the active event's state is `snoozed`, it SHALL NOT call `transition` (the
state machine does not accept `Resolve` from `Snoozed`) and SHALL leave the row unmodified,
returning `None`. If no active event exists, it SHALL return `None` without writing.

#### Scenario: Active firing event — resolves
- **WHEN** `resolveInternal(ruleId)` is called for a rule with an active `firing` `AlertEvent`
- **THEN** that event transitions to `state = resolved` with `resolvedAt` set, and the method
  returns `Some(resolved)`

#### Scenario: Active acknowledged event — resolves
- **WHEN** `resolveInternal(ruleId)` is called for a rule whose active event is `acknowledged`
- **THEN** that event transitions to `state = resolved` with `resolvedAt` set

#### Scenario: Active snoozed event — left untouched, not resolved
- **WHEN** `resolveInternal(ruleId)` is called for a rule whose active event is `snoozed`
- **THEN** the event's state and `snoozedUntil` remain unchanged, no row is written, and the
  method returns `None`

#### Scenario: No active event — no-op
- **WHEN** `resolveInternal(ruleId)` is called for a rule with no active (non-resolved) event
- **THEN** no row is written and the method returns `None`

### Requirement: The firing upsert reports new firings and is serialised per rule

`upsertFiringInternal` SHALL return the event together with whether it newly fired: true when it inserted an event or
returned a snoozed one to `firing`, false for every other re-fire. It and `resolveInternal` SHALL take a per-rule lock
for their transaction, so that concurrent evaluations of one rule, on any number of server instances, leave at most
one active event. They SHALL wait for a lock for a bounded time only; running out of it is a failure of that rule's
evaluation.

#### Scenario: Two instances evaluate one rule at once

- **WHEN** two breaching evaluations of a rule with no active event run concurrently
- **THEN** one active event exists and exactly one of the two reports that it newly fired

#### Scenario: Re-fire of a snoozed event

- **WHEN** a snoozed event is re-fired before and then after its snooze ends
- **THEN** the first does not report a new firing and the second does

#### Scenario: The lock is held too long

- **WHEN** another session holds a rule's lock for longer than the bound
- **THEN** that rule's evaluation fails and is logged, no event changes, and the run succeeds
