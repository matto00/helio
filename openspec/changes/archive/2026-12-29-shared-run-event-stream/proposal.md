## Why

An open dashboard holds one event stream per pipeline, reopens it after every run, and then reads each panel separately. Over
HTTP/1.1, 7 pipelines use up the browser's connections and cards stop updating. One pipeline that runs every 5 s with 3 panels
costs 105 of an account's 120 requests a minute. Live schedules (HEL-2258) can't work on that.

## What Changes

- New `POST /api/run-events`: one event stream for all pipelines of a page. It stays open across runs, starts with each pipeline's
  latest finished run (so a reconnect catches up), and checks access and the session again while it is open.
- New `POST /api/run-reads`: one request with up to 100 reads (rows, Output metadata, history, insight, pipeline summary). Each
  read answers exactly as its single route does. The reads have a cap of their own (1,200 a minute); no existing limit changes.
- A sorted or filtered joint read of a large Output counts as several, one more per full 10,000 rows, and the check whether a column may be
  filtered is remembered until the rows are written again. One small new table (V178) holds a version per saved table.
- The dashboard uses both. Runs that finish close together are joined: at most one refresh every 2 seconds. Output metadata is
  no longer read again after every run, but at most once a minute.
- While the cap holds a refresh back, the dashboard says that updates are delayed, and repeats the refresh.
- The pipeline page keeps `GET /api/pipelines/:id/run-events` unchanged, and older pages keep working on it.

## Capabilities

### New Capabilities
- `dashboard-run-event-stream`: the shared stream: contents, access while open, lifetime, limits.
- `joint-run-reads`: the joint read: contents, same answers as single reads, limits.

### Modified Capabilities
- `panel-run-refresh`: one connection per page instead of per pipeline; runs are joined; the refresh is one request.
- `pipeline-run-sse`: a terminal event ends only single-pipeline subscriptions; the dashboard compares with what the stream sends.
- `panel-data-remount-reuse`: Output metadata read less than a minute ago survives a run; an edit still invalidates it.
- `api-origin-url-resolution`: the dashboard's stream has a new address.

## Impact

Backend: `PipelineRunRegistry`, two new routes and their limits, one batch access check, one batch latest-run read. Frontend:
`pipelineRunFanout.ts` and what it calls, five read functions, the dashboard meta row. Schemas, API contract skill, docs.

## Non-goals

- Public pages and people who only have the dashboard shared to them (they poll panel-status, as today).
- HEL-2273's gaps G2, G3 and G5. Opening a dashboard still reads each panel's rows separately. No flag or setting.
