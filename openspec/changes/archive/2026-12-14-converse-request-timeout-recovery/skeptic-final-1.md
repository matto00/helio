## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 4526ecf91099e9ac548a6f70fec48405fbaa0690. Base resolved live with `resolve-review-base.sh`: 16c120c7d18db3c55b82d76187cd6ad117dff7b4.
The diff touches no file under `infra/` or `.github/`, so the owner's no-infra/deploy ruling holds.

### What I verified (with evidence)

**AC1: the cause is confirmed.** The executor's probe (`task-1.1-cause-probe.txt`) shows a 25 s turn under the real config getting a plain-text 503 at 20016 ms from `pekko-http`, with no `Access-Control-*` headers. That explains the browser's bare "Network Error". My own run of `ConverseRequestTimeoutSpec` agrees: the server layer answers outside `cors()`, and the route's handler now adds the CORS headers back.

**AC2: a turn longer than 60 s returns 200 on the shipped config.** I added this probe myself, because no earlier evidence covered it. I created a detached scratch worktree at HEAD and added a scratch spec, `SkepticLongTurnProbeSpec`, built on the lane's `ConverseSocketHarness`. It binds a real socket, runs the real `ApiRoutes`, and uses a fake transport delayed on the scheduler (no model call). The server config was left exactly as shipped; I raised only the in-process client's own idle-timeout so the probe client would not hang up first.
- Shipped `application.conf`, 270 s converse timeout, 65 s turn: `status=200 elapsedMs=65261 acao=Some(http://localhost:5173)`.
- The same run with `pekko.http.server.idle-timeout = 60s` (the old default): `StreamTcpException: Connection reset`, with no response at all.
- This proves the `idle-timeout = 300 s` raise is load-bearing and ordered correctly (300 s idle > 270 s converse > 20 s general). Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2038/evidence/.concertino/skeptic-shots/long-turn-probe.txt` and `.../SkepticLongTurnProbeSpec.scala.txt`. The scratch worktree has been removed.

**The 503 carries the CORS headers a browser needs.** I ran `testOnly com.helio.api.routes.assistant.*` myself: 45 succeeded, 0 failed. The 503 on the wire was `Access-Control-Allow-Origin: http://localhost:5173`, `Access-Control-Allow-Credentials: true`, `Access-Control-Expose-Headers: Retry-After`, and its body was the fixture. The spec asserts that its CORS header set equals the set on a 200 for the same Origin. An exact origin plus credentials is enough for a credentialed XHR to read the response. The preflight is still answered by `cors()` before the route runs, so it is never timed out. A request with no Origin gets no CORS headers, matching the rest of the tree. Another route (`/dashboards/:id/ask`) still ends at the 2 s scaled default, so the raise applies to converse only.

**No second converse request, no double charge.**
- `httpClient` has only a 401 interceptor, no retry interceptor. Recovery polls only `GET /:id` (`awaitSavedTurn`) and never posts.
- The composer locks on `busy = sending || converseInFlight[id]`. The palette auto-send sends once per hand-off key.
- The backend spec asserts `slow.calls == 1` and `usageToday == 1` after a timed-out turn lands.
- Live check: I made a converse POST fail at the network level in the running app. `window.__conv` counted exactly 1 POST while the UI sat in recovery.

**No bare "Network Error" reaches the UI.**
- `composerErrorMessage` maps both a "Network Error" string and an empty or "Network Error" payload message to the generic copy, and maps the client codes to their own copy.
- `ChatPage` auto-send uses the same function. A `createConversation` failure is an `Error`, so it shows "Failed to send message.".
- The jest suites assert this, and so does e2e (`toHaveCount(0)` for "Network Error" on the composer, palette and 503 paths).

**The recovery window is coherent.** The server answers at 270 s, under Cloud Run's 300 s, so the browser gets our CORS-carrying 503 rather than Cloud Run's 504. A 504 or a missing response is also treated as a cut-off. Polling continues for 300 s after the cut-off, every 3 s. It stops on a key match, a session change, a 401/403/404, or 5 consecutive network failures. That bounds the worst case at about 570 s from send, which fits D5 and the owner's line that anything longer belongs to HEL-721.

**AC3 and AC5 are covered by tests, and I re-ran them myself.**
- `npx jest --maxWorkers=3 src/features/assistant`: 23 suites, 190 tests passed.
- Lint passed (0 warnings), `typecheck` passed, Prettier passed on every changed file, and `check:schemas` passed.
- Playwright `e2e/hel2038-converse-cutoff-recovery.spec.ts` on the lane servers and lane DB with 2 workers: 3 passed (composer abort, palette auto-send, 503 body).

**UI and design judgment.** The only visual change is the copy inside the existing `.message-composer__sending` status span (shared `Spinner`, existing tokens). No new style was added.
- Dark at 1440: `/home/matt/Development/helio/.concertino/runs/HEL-2038/evidence/.concertino/skeptic-shots/recovering-light-1440.png`. The filename is misleading: this image is the dark theme.
- Light at 1440: `.../recovering-light-true-1440.png`.
- Light at 375: `.../recovering-light-375.png`.
- Both themes have the same layout. Input, model picker and Send are disabled. The text is legible in both themes and matches the sibling "Sending…" treatment.

**Iron Laws.** The root cause was confirmed by a probe before the fix. Red-first evidence exists (`red-*.txt`). The evaluator's cycle-3 mutation table is consistent with the tests I read. I did not re-run those mutations; the long-turn probe above is my independent red/green.

### Verdict: CONFIRM

### Non-blocking notes
- At 375 px the status wraps to three lines ("The assistant / is still / working…") and squeezes the model picker to "Server …". It stays inside the card with no overflow, but a shorter mobile label or moving the status above the actions row would read better.
- A network error on a request that never reached the server looks the same as a cut-off. The composer will then show "still working" for up to 300 s before the expired copy. This is inherent to the design (D5) and HEL-721 removes it, but it is a UX cost worth knowing about.
- `idle-timeout = 300 s` is global, so it also lengthens how long a stalled or idle connection is tolerated (60 s to 300 s). Behind Cloud Run this is acceptable, and the conf comment documents it.
- A reply picked up by recovery comes from `GET`, so it carries no `stopReason`, `hopBudgetExhausted` or `searchedWithNoResults`. A turn recovered after a cut-off will not show the stop badges.
- Housekeeping: I registered one throwaway user, `skeptic-hel2038@example.test` (beta), in the lane DB `helio_hel2038`, plus one conversation. Nothing was written to the shared DB.
