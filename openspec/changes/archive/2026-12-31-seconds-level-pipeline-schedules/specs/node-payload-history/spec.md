## MODIFIED Requirements

### Requirement: Payloads are written with the node snapshot, under caps and tier limits
On a real, unblocked, successful run (the same runs that record summary history), the system SHALL store one
payload per materialized node when at least one Output on that node has `historyPayloads: true`. A run started by a live schedule
(trigger source `live`) SHALL store none and log no warning about it; its summary point SHALL be written as before (owner decision,
HEL-2258). The payload SHALL
hold the node's full row set as a single JSON array and SHALL be written in the same transaction as that node's
snapshot replace and summary insert. Only the opted-in Outputs' history points SHALL reference the payload. A
payload SHALL NOT be stored when the pipeline owner's tier allows zero payload runs, when the row count exceeds
the configured row cap (default 1000), or when the serialized array exceeds the configured byte cap (default
1 MiB). In the over-cap case the summary SHALL still be written and a WARN SHALL be logged. A payload SHALL never
be truncated.

#### Scenario: Free tier writes nothing
- **WHEN** a free-tier user's opted-in Output's pipeline runs successfully
- **THEN** its summary point is recorded with no payload, and no payload row exists for the pipeline

#### Scenario: Over the byte cap
- **WHEN** an opted-in beta-tier node produces rows whose serialized array exceeds the byte cap
- **THEN** no payload is stored for that run, the summary point is recorded, and a WARN is logged

#### Scenario: Over the row cap
- **WHEN** an opted-in owner-tier node produces more rows than the row cap
- **THEN** no payload is stored for that run and the summary point is recorded

#### Scenario: Atomic with the snapshot
- **WHEN** the payload insert fails during a node's write
- **THEN** that node's snapshot replace and summary insert are rolled back too

#### Scenario: Dry run writes nothing
- **WHEN** an opted-in Output's pipeline is dry-run
- **THEN** no payload is stored

#### Scenario: Live run
- **WHEN** an opted-in owner-tier Output's pipeline is run by a live schedule, and then by hand
- **THEN** both runs have a summary point, only the manual run has a payload, and payloads stored earlier are still there
