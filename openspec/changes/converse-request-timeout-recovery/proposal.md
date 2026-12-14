## Why

A converse turn that runs longer than Pekko's 20 s default request timeout is answered with a timeout response the
browser shows as a bare "Network Error", while the turn keeps running and is saved. Users retry, see duplicates, or
give up on a reply that was coming (HEL-2038).

## What Changes

- The converse route (`POST /api/assistant-conversations/:id/converse`) gets its own request timeout, longer than
  the 20 s server default and under Cloud Run's 300 s request limit; every other route keeps the 20 s default.
- When that timeout fires, the response is a JSON `503` with a stable `code` and the same CORS headers a normal
  response carries, so the browser can read it.
- The server's connection idle timeout is checked against the new route timeout and raised in `application.conf`
  only if it would cut the request first.
- The client treats a cut-off converse (timeout response, gateway timeout, or no response at all) as "still
  working": it keeps the working indicator and polls the conversation until the saved turn (matched by the HEL-698
  idempotency key) appears, then shows it. No second converse request is sent, so a recovered turn is charged once
  and appended once.
- If the poll window ends with no saved turn, or the failure is a real error, the composer shows a clear message,
  never a bare "Network Error".

## Non-goals

- No infra or deploy change (no Cloud Run `--timeout`, nothing under `infra/` or deploy workflows): owner ruling.
- No streaming; a turn beyond 300 s is HEL-721's job.
- No change to tier gating, the beta daily limit, the web-search budget, rate limits or the tool-loop hop budget.

## Capabilities

### New Capabilities

### Modified Capabilities

- `assistant-live-converse`: the converse route has its own timeout under 300 s and a CORS-readable timeout response.
- `assistant-send-reliability`: a cut-off send is recovered by polling for the saved turn instead of failing at once.

## Impact

- Backend: `AssistantConversationRoutes.scala` (route timeout + handler), CORS header construction shared with
  `ApiRoutesServiceWiring.corsSettings`, possibly `application.conf` (`pekko.http.server.idle-timeout`).
- Frontend: `assistantConversationsSlice.ts` converse thunk (recovery extracted into its own module), the composer's
  working/error state and error copy.
- Tests: a backend real-socket test of a turn longer than the default limit; jest + Playwright recovery tests.
