## Why

Some proxies hold the dashboard's run stream back. The page then waits up to 80 seconds before it falls back to asking for
the latest runs, on every dashboard opened (HEL-2276). In the fallback it sees only the newest run, so a successful run
hidden by a later failed, dry or still running one may never reach the cards. And on phones the refresh button is replaced
when the "refreshed ..." text arrives, which loses focus and presses and fails CI often. The owner holds the next release for this.

## What Changes

- The phone refresh button is kept when the line's text arrives.
- The page remembers for the visit that the stream doesn't get through, starts the fallback at once on the next dashboards,
  keeps trying the stream, and goes back to it when it works.
- `GET /api/pipelines/:id/runs/latest` also names the newest succeeded and the newest finished run (`finishedRuns`). The
  existing fields stay. The fallback uses it.
- In the fallback, a run found soon after it ended is refreshed once more at the next look, because its rows may still have
  been being stored.
- The test `hel2269` "twenty pipelines" seeds and runs in parallel (measured: seeding and running took its time, no run came late).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `panel-run-refresh`: what the page remembers, how it recovers, and that no succeeded run is hidden in the fallback.
- `pipeline-run-record-read`: the latest-run answer names the latest finished runs.
- `pipeline-run-sse`: the one repeated announcement without a stream.
- `mobile-dashboard-pull-refresh`: the button keeps its place, focus and presses.

## Non-goals

- New text, notices or controls on screen; how often the fallback looks (every 30 seconds per pipeline); the public dashboard page;
  access rules; the stream route itself; `helio-mcp` (it does not use this route). No migration.

## Impact

`DashboardRefreshLine.tsx`, `runEventStream.ts`, `pipelineRunRecord.ts`, `pipelineRunFanout.ts`; `PipelineRunQueries`,
`LatestRunResponse`; a new `schemas/pipelines/latest-run-response.schema.json`; the api-contract skill.
