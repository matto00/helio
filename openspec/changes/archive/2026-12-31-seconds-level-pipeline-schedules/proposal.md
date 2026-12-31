## Why

"Viewers right now" needs a refresh every few seconds. The form and the API already accept `5s`, but the scheduler looks
only every 30 seconds, a slow run holds up every other schedule, two backends can both start one due run, and live runs
would use up the owner's run budget.

## What Changes

- A schedule faster than once a minute is **live**. Live runs start close to their due time, from 5 seconds up.
- Limits by tier: free 0, beta 3, owner 10 live schedules. They hold in the API, the form and helio-mcp.
- BigQuery, Snowflake, Cloud Storage and S3 sources, AI, write-back and `convertformat` steps, more than 20 steps, or more
  than 1,000 rows, or more than 1 MB of saved rows are not allowed. Adding one to a live pipeline is refused on every write path.
- A live schedule that breaks a rule another way, including one that exists today, is set to 1 minute with a notice.
- With nobody watching for 5 minutes, a live schedule runs once a minute.
- Every scheduled run is claimed once, and a slow run no longer delays other schedules.
- Live runs have their own trigger source, history cap and bound, and add no audit entry per run.
- A "Live" badge on Output panels refreshed every minute or faster, for signed-in viewers.
- Every run writes only the saved rows that changed, so the database log shrinks (owner decision).
- Migration V179.

## Capabilities

### New Capabilities
- `live-pipeline-schedules`: what a live schedule is, its limits, timing, slow-down, notice, bounds and badge.

### Modified Capabilities
- `pipeline-scheduler-runtime`: one atomic claim; ticks do not wait for runs; the `live` source.
- `pipeline-run-guard`: live runs are exempt from both limits.
- `pipeline-run-execution`: live runs have their own retention.
- `pipeline-run-provenance`: the `live` trigger source.
- `audit-mutation-instrumentation`, `audit-actor-attribution`: no entry per live run.
- `pipeline-schedule-crud-api`, `pipeline-schedule-config-ui`, `mcp-pipeline-schedule-tools`: limits, messages, notice.
- `dashboard-grantee-access`: `live` in the panel status.
- `node-snapshot-persistence`, `joint-run-reads`: a write changes only rows that differ.
- `node-payload-history`: live runs store no copy of their rows; `output-history-payloads-toggle`: the words that say so.

## Impact

Scheduler, schedule service, run admission, step and source writes, Output and panel-status responses, schedule dialog and
chip, panel header, helio-mcp, `schemas/`, the API contract and env-vars skills.

## Non-goals

The shared dashboard event stream and joint row read (HEL-2276). Live public pages (HEL-2259). Waking a stopped server
(HEL-2045). The Twitch source. Email about changed schedules.
