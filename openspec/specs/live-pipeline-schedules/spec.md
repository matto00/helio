# live-pipeline-schedules Specification

## Purpose
Defines live schedules (faster than once a minute): when their runs start, who may have how many, what a live pipeline may
not contain, when a schedule is slowed and how the user is told, and which Outputs show the "Live" badge.

## Requirements

### Requirement: A live schedule runs close to its due time
An enabled interval schedule under 60 seconds is a live schedule. While its pipeline is watched, the system SHALL start its runs
close to their due time, at most one run of the pipeline at a time. When no live schedule exists, the scheduler SHALL issue no
additional database statements.

#### Scenario: Every five seconds
- **WHEN** a watched pipeline has a `5s` schedule and its runs are short
- **THEN** its runs start about every 5 seconds and the times do not drift

#### Scenario: Run slower than its interval
- **WHEN** a live run is still open at the next due time
- **THEN** no second run starts until it ends, and missed times are not replayed

#### Scenario: No live schedules
- **WHEN** no enabled live schedule exists
- **THEN** a scheduler tick issues the same number of statements as before this change

### Requirement: Live schedules are limited by speed and tier
The API SHALL refuse an enabled schedule faster than 5 seconds with `400`, and one that would exceed the owner's number of live
schedules (free 0, beta 3, owner 10) with `409` and code `LIVE_SCHEDULE_NOT_ALLOWED`. Both messages SHALL say what is allowed.
`GET /api/pipeline-schedules/live-limits` SHALL return the caller's minimum interval, limit and use.

#### Scenario: Free account
- **WHEN** a free-tier owner saves an enabled `5s` schedule
- **THEN** the answer is `409`, the message says live schedules are not included and that 1 minute or slower is, and nothing is stored

#### Scenario: Last place taken twice
- **WHEN** a beta owner with 2 live schedules enables two more in parallel
- **THEN** exactly one succeeds

#### Scenario: Paused schedule
- **WHEN** a live schedule is disabled
- **THEN** it does not count, and enabling it again applies every rule

### Requirement: Expensive pipelines cannot be live
A live schedule SHALL be refused with `409` when the pipeline reads a BigQuery, Snowflake, Cloud Storage or S3 source as a root or
through a step, has an enabled `analyzewithai`, `generatetext`, `upsertsource` or `convertformat` step, has more than 20 enabled steps,
or is known to hold more than 1,000 rows in any source read, step or result. That is known from its last successful run, or from a later
failed or blocked run that passed 1,000; only a successful run SHALL lower it. It SHALL also be refused while the rows the pipeline has saved, all
its saved tables together as stored, are more than 1 MB (1,048,576 bytes). A step type or source kind nobody has classified SHALL be refused.
A source read refused for its size SHALL count as past the row limit, and the message SHALL say the source is too large to read, without
naming a row count. A read refused for any other reason (an expired sign-in, a switched-off source, a TLS setting, a busy server) SHALL NOT.

#### Scenario: Source too large to read
- **WHEN** a live run's source read is refused for its size
- **THEN** the schedule is set to `1m` and the notice says the source is too large to read

#### Scenario: Sign-in expired
- **WHEN** a live run fails because a source's sign-in expired
- **THEN** the schedule keeps its speed

#### Scenario: AI step
- **WHEN** an owner saves a `10s` schedule on a pipeline with an enabled AI step
- **THEN** the answer is `409` and names the reason

#### Scenario: Large source, small result
- **WHEN** the last successful run read 5,000 rows and kept 10
- **THEN** a live schedule is refused, and the message says to run the pipeline again after reducing the rows

#### Scenario: Allowed sources
- **WHEN** the pipeline reads REST, SQL, Twitch, file, dataset or webhook sources
- **THEN** the source does not prevent a live schedule

#### Scenario: Few but very wide rows
- **WHEN** the pipeline's saved rows are 300 rows that each take 5 KB as stored and its owner saves a `5s` schedule
- **THEN** the answer is `409`, the message gives the size and the limit of 1 MB, and says to run the pipeline once after reducing it

#### Scenario: Big pipeline from before the change
- **WHEN** a pipeline's last successful run before the deploy stored a result or step count of 50,000 rows, whether or not a failed run came after it, and its owner saves a `5s` schedule
- **THEN** the answer is `409` and names the row limit

### Requirement: A live pipeline refuses what it may not contain
While a pipeline has an enabled live schedule, every write path SHALL refuse a change that adds something the rules above exclude,
with `409`, code `LIVE_SCHEDULE_REFUSED` and a message to slow the schedule first. The refusal SHALL name only what the caller sent.
When a patch set is refused only while it is being applied, the answer SHALL be that
route's usual rolled-back result with the same message, and nothing SHALL stay changed. Changes that add nothing excluded SHALL work as before.

#### Scenario: Step added by a patch set
- **WHEN** a patch set adds an AI step to a live pipeline
- **THEN** it is refused and nothing is changed

#### Scenario: Editor who is not the owner
- **WHEN** an editor grantee adds an excluded step
- **THEN** the message tells them to ask the owner

#### Scenario: Source added
- **WHEN** a caller adds an S3 source to a live pipeline
- **THEN** it is refused before any source is created

### Requirement: A live schedule that breaks a rule is set to one minute with a notice
When an enabled live schedule breaks a rule outside a refused write, including a schedule stored before this change, the system SHALL
set it to `1m`, keep its former value and the reason, and show both on the schedule. It SHALL do so before reading an excluded source
or running an excluded step. When an owner has more live schedules than the tier allows, the oldest SHALL keep their speed. Saving the
schedule SHALL clear the notice.

#### Scenario: Schedule from before the change
- **WHEN** a stored, enabled `1s` schedule is first seen after the deploy
- **THEN** it becomes `1m` and `GET /api/pipelines/:id/schedule` returns `slowedFrom: "1s"` and a reason

#### Scenario: Stored schedule that keeps the rules
- **WHEN** an owner-tier account has a stored, enabled `10s` schedule on an allowed pipeline
- **THEN** it is unchanged and runs every 10 seconds

#### Scenario: Tier change
- **WHEN** an owner with 3 live schedules drops to the free tier
- **THEN** all 3 are set to `1m` with the tier as the reason

#### Scenario: Too much data
- **WHEN** a live run has saved more than 1 MB of rows
- **THEN** the schedule is set to `1m` with the reason before another live run starts, and saving a live schedule is refused until a run has saved 1 MB or less

#### Scenario: Too many rows
- **WHEN** a live run holds more than 1,000 rows, whether it then succeeds, fails or is blocked
- **THEN** the schedule is set to `1m`, and saving a live schedule again is refused until a run within the limit has succeeded

### Requirement: An unwatched live schedule slows to once a minute
A pipeline is watched while a signed-in user has a dashboard that shows it open on any backend; having only the pipeline's
own page open does not count. After 5 minutes unwatched, its live schedule SHALL run once a minute, and SHALL return to its own speed when it is watched again. Public link visitors SHALL NOT count.

#### Scenario: Watched on the other backend
- **WHEN** a viewer's stream is open on backend A and backend B runs the schedule
- **THEN** the schedule keeps its speed

#### Scenario: Opened again
- **WHEN** someone opens the dashboard of an idle live pipeline
- **THEN** its next run starts within its interval rather than after up to a minute

### Requirement: Live runs are bounded and leave other runs alone
Live runs SHALL be recorded with trigger source `live`, SHALL NOT use the owner's run budget or concurrent-run limit, and SHALL have a
limit of their own per owner and per backend. At most the 50 newest and the 10 newest failed live runs SHALL be kept per pipeline, and they SHALL NOT remove other runs from history. A live
run SHALL add no audit entry; setting, changing or automatically slowing a schedule SHALL add one.

#### Scenario: Budget untouched
- **WHEN** live runs are running at the account limit
- **THEN** the owner can still start as many manual and other scheduled runs as before

#### Scenario: Slow provider of another account
- **WHEN** one owner's live runs all wait on a slow provider
- **THEN** another owner's live schedules still start close to their due time

#### Scenario: Manual run kept
- **WHEN** a live pipeline has run 300 times since a manual run
- **THEN** the manual run is still in the run history

### Requirement: Signed-in viewers see which Outputs are live
An Output panel whose pipeline has an enabled schedule of 60 seconds or less SHALL show a "Live" badge to every signed-in viewer of the
dashboard. Public pages and public responses SHALL show and carry nothing about it.

#### Scenario: Shared dashboard
- **WHEN** a signed-in user with only the dashboard shared to them opens it
- **THEN** the badge shows, from the panel-status response

#### Scenario: Public link
- **WHEN** the same dashboard is opened through a public link
- **THEN** there is no badge and no `live` field in any response
