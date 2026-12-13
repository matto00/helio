## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD e43bfad3a1c1e4ae3278c32c516fbeaa3f33750e (red becae6de1, fix e43bfad3a), base 33ca086cb (resolved live).
Test-only change: 5 e2e files plus change-dir artifacts. No `frontend/**` or `backend/**` file changed.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (reproduce): NOT reproduced. The record is honest and has run counts: 72 base cell executions under the
  CDP throttle (rates 6/10/14) and capped host load (2 busy loops, 6 runs), 0 timeouts. The ticket's driver brief and
  design D1 name this outcome and its fallback: reasoning plus a forced-slow-boot test, with no further load. The
  executor took that path. It did not reinterpret the AC.
- AC2: all three boot windows (`routes.ts:41`, `narrow.ts:98`, `cell.ts` `newCell` `/dashboards`) now call
  `gotoAndAwaitAppBoot`, which waits on `GET /api/auth/me` (registered before `goto`, 30 s bound, error message names
  the stage). `data-theme` keeps its default window. This matches D2 and D4.
- AC3: 21 runs of narrow-390 under the probe's load are green, correctly labelled NON-DISCRIMINATING. Every guard spec
  file was run green once.
- Tasks 1.1-2.4 are all checked and match the diff. No scope creep: HEL-2110 and HEL-2112 are not folded in.
- C1 holds. I re-ran the red myself (below): the failure is the 5000 ms `toHaveAttribute` expect, not `goto` or a test
  timeout. The delay is injected after `load` (an inline module's `load` listener plus `setTimeout`).

### Phase 2: Code Review — PASS
Gates, my own runs at HEAD:
- `npm run lint`, `npm run format:check` and `npm run check:e2e-types` all exit 0.
- `npm test` and the frontend build were not triggered: no `frontend/**` file changed.

Fresh e2e evidence (lane servers 7543/10450, lane DB, 2 workers, nice -n 19):
1. **Forced-slow spec at HEAD:** `--repeat-each=4`, 4/4 passed in 9.3-9.6 s each. Deterministic by construction:
   React cannot commit before load+7 s, and both bounds are far from that number (a 5 s window on the old pattern,
   30 s on the helper). At ~9.5 s for one test it is well under the shard median of ~47 s (`e2e/shard-weights.tsv`).
2. **The red reproduced by me:** I checked out the red commit becae6de1 (the old pattern: plain `goto` plus the
   default-window assertion) in a detached scratch worktree, since removed. Run with `--repeat-each=2`, 2/2 failed at
   `expect(locator).toHaveAttribute ... Timeout: 5000ms`, with the call log showing `<html lang="en">` 9 times. That
   is the same failure as `evidence-guard-red.txt`.
3. **Mutation (a):** it is behaviourally the old pattern (the request wait is never awaited), so it is red for the
   same reason, consistent with item 2. **Mutation (b)** is dropped with a sound reason: on a normal boot the probe
   puts `auth/me` at load+41 ms and `goto` resolving at load+37 ms, so late registration is a race and no
   deterministic case can kill it. D3 allowed this outcome, and the reason is recorded.
4. **Cold dev-server run:** I tested whether a cold dev server could be the late stage, because the HEL-2099 failures
   happened on one. I stopped the servers, moved `frontend/node_modules/.vite` aside so dependency optimisation
   started from nothing, restarted, and ran narrow-390 at HEAD immediately: 8/8 green. The Vite log shows no
   "optimized dependencies changed / reloading" line, and the cache regenerated with the same 54 deps.
5. **Other guard specs:** routes-dense plus overlays-chrome at HEAD, 12/12 green. This exercises the `routes.ts` call
   site.

**Is the probe's explanation consistent with the ticket's timeouts?** Yes, with one caveat.
- The probe shows correctly what the old 5 s window covers: only work still outstanding after `load`. That is React's
  first commit (20-40 ms warm, up to 0.8 s at 10x CDP throttle). So the timeline explains why it did not reproduce.
- It does NOT name what stretched that stage past 5 s in HEL-2099.
- I checked the HEL-2099 record (`.concertino/runs/HEL-2099/evidence/scratch/cycle2.json`). Both failures were on a
  cell's second navigation, on a dev server started seconds earlier. Every one of the 9 polls saw
  `<html data-canvas data-type-style data-density>` and no `data-theme`.
- Those three attributes come from `frontend/app.html`'s pre-paint inline script, which reads the cached
  `helio-appearance`. They do not come from `main.tsx`, so HEL-2099's note that "main.tsx had run" was an
  over-reading.
- `data-theme` was null from the first poll, which starts at about `goto` resolve, roughly load+40 ms. That means the
  second document had not committed, rather than committed and then reloaded.
- A pre-commit delay of any cause is exactly what the fix covers. The page-level `waitForRequest` also catches the
  `auth/me` of a document that reloads before its first commit.
- The one shape it would not cover is a reload AFTER the first commit, such as a Vite dependency re-optimisation
  reload. Two things argue against that shape: the HEL-2099 call log, and my cold-cache run, which produced no
  reload.

Code quality:
- `appBootWait.ts` is 28 lines: typed, bounded, with a named constant and a message naming the late stage. Its
  `booted.catch(() => undefined)` is justified in a comment: it prevents an unhandled rejection when `goto` fails.
- No dead code, no `any`, imports follow the existing style, and every file stays far under 400 lines.
- The ordering claim holds:
  - `ThemeProvider` is the parent, so `App`'s mount effect flushes first in the same passive-effect pass.
  - The XHR is sent on a later microtask, after the whole flush, so `data-theme` is set before the request goes out.
  - The probe agrees: theme set at 1639 ms, request seen at 1641 ms.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file changed.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- The forced-slow spec pins the helper, not the three call sites. Reverting any of `routes.ts:41`, `narrow.ts:98` or
  `cell.ts:141` to a plain `page.goto` keeps every test green, so only review protects the call sites. This is
  acceptable for a test-only change.
- `test.setTimeout(30_000)` in `e2e/hel2111-contrast-guard-boot-wait.spec.ts:15` equals `APP_BOOT_TIMEOUT_MS`.
  - On a pathologically slow host, the test timeout would fire before the helper's named-stage message.
  - Setting the test timeout above 7 s + 30 s + 5 s (e.g. 45 s) would let the message surface.
- `evidence-base-red.txt` says "The timeline explains why". That is true of the non-reproduction. It would read more
  accurately if it said the HEL-2099 >5 s pre-commit stage stays unidentified, and was not observed under capped load
  or a cold dependency cache.
- Follow-up candidate, not filed: the guard's `newCell` dashboard-button assertion still spends one default 5 s
  window on the `auth/me` response plus `GET /api/dashboards`. D4 states this plainly as out of scope.

Housekeeping: I started the lane servers and stopped them with stop-servers.sh; ports 7543 and 10450 are confirmed
free. The scratch worktree is removed. I added no CPU load. The worktree's git status is clean.
