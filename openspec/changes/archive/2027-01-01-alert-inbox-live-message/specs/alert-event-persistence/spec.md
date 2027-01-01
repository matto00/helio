## ADDED Requirements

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
