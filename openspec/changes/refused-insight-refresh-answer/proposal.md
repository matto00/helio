## Why

Since HEL-1882 a manual or pin insight refresh re-checks the requester's owner-or-editor access when the render starts.
That check runs after the route has already answered `202 {started: true}`, so a requester who lost access in between
is told a render started when none did, and nothing appears in `lastAttempt` to correct it.

## What Changes

- The refresh request waits for the render-start access re-check (one database read, never the model) before it
  answers. When the check refuses, the request answers the route's existing refusal for that state instead of `202`:
  `403` with the viewer message when the requester is now a viewer, the same `404 Output not found` a stranger gets
  when the grant is gone or the pipeline is deleted.
- An admitted render starts directly from that check, so there is no new gap between the check and the render.
- No attempt row is written for a refused render (option (b) only). The response body shape, the attempt statuses and
  the role shaping of `/insight` and `/insight/history` are unchanged.
- The schema description and CLAUDE.md endpoint text state that the 403/404 can also come from the render-start check.

## Capabilities

### New Capabilities

### Modified Capabilities
- `insight-render-triggers`: a manual refresh refused at render start answers 403/404 instead of an unchanged 202.

## Impact

- `backend/src/main/scala/com/helio/services/insights/InsightRenderService.scala` (refresh path only).
- `backend/src/test/scala/com/helio/services/insights/InsightRefreshGrantRecheckSpec.scala` (race harness).
- `schemas/outputs/output-insight-refresh-response.schema.json` (description only), `CLAUDE.md` endpoint text.
- No migration, no frontend change: the web client already treats a non-2xx refresh as a failed refresh.

## Non-goals

- Recording a refused attempt as a row (option (a)): it would need a new user-visible attempt status (a product call)
  and would record activity for a user who no longer has access.
- Changing automatic (run, daily, catch-up) renders, which act for no user.
