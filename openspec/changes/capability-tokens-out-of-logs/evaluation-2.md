## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed commit: `125e5b8d8abf0a582cb6edf9054fca6df37d6f9b`, which sits on top of `6f2810249`. Diff base resolved live: `bbd25d47ccd0b864480308f9146f367f9982568a`.

**Scope claim verified.** `git diff --name-only 6f2810249 HEAD` lists only:
- the guard spec `CapabilityTokenNoLogSinkSpec.scala`
- `design.md`, `tasks.md`, `mutation-runs.txt`, `residuals.md`, the spec delta, and `evaluation-1.md`

No file under `frontend/`, `e2e/`, `backend/src/main` or `shared-test-fixtures/` changed. The cycle-1 frontend gates (lint, format, jest, build) and the e2e runs therefore still apply to the same tree. As a cheap sanity check I re-ran `format:check` (pass) and `openspec validate --strict` (valid).

### Phase 1: Spec Review — PASS

- **CR2 (Slick carve-out) is resolved.**
  - The exemption now covers only `slick.*` events below INFO, and only the OAuth `state` canary.
  - The spec delta names the carve-out in its own scenario, and the OAuth scenario points to it.
  - `residuals.md` lists the page URL, Cloud Run request logs, request-line logging outside the guard, Slick `LOG_LEVEL=DEBUG`, and paths the guard does not drive.
- **CR3 (D5a) is resolved.** D5a and task 4.4a now name the 6 files that were actually rewritten, and explain why the viewer and provenance tests were left alone.
- **Constraints C1-C4 still hold.** This cycle touched no HEL-499 files and no non-D5a tests.

### Phase 2: Code Review — FAIL

**Specs run fresh at HEAD, all green (15 tests):** `CapabilityTokenNoLogSinkSpec`, `ShareTokenHeaderRoutesSpec`, `LogSafeUriSpec`, `CompletionTokenNoLogSinkSpec`.

I probed the guard in a throwaway detached worktree under `.concertino/scratch/HEL-1861/`, which has since been removed. No delivery code was modified.

- **Probe B: the narrowed Slick filter works.** The executor did not re-mutate it, so I did. I logged `LoggerFactory.getLogger("slick.probe").info("probe " + oauthState)` before `drainBus()`. The guard went red with `a log event contains the capability canary-oauth-state-…: Some("probe canary-oauth-state-…")`. An INFO-or-higher `slick.*` event carrying the state is no longer hidden.
- **CR1 is fixed for 5 of the 7 forced requests, but not for the two `panels` requests.**
  - The OAuth callback now has an explicit assertion, and the completion GET is correctly moved to a labelled rejection case.
  - However, the per-path check is `handlerLines.count(_.contains(p)) should be >= reqs.size`, a substring match. The `panels` path `/api/dashboards/<d>/panels` is a prefix of every sub-route handler line (`…/panels/<b>/rows`, `…/history`, `…/insight`). Those four lines therefore satisfy the "need 2" for `panels` whether or not either panels request reached the handler.
  - **Probe A confirmed it.** I changed only the two forced `panels` requests to `?token=probe-wrong` and `X-Share-Token: probe-wrong`, which give a 404 with no exception and no handler line. The guard stayed green (`Tests: succeeded 1, failed 0`). The non-vacuity check is still vacuous for 2 of the 7 forced requests, which is the D4 gap CR1 asked to close.
- **M4 (the OAuth handler line suppressed, so the guard fails) is consistent with the new explicit OAuth assertion.** I did not re-run it. The OAuth path is unique, so the substring problem does not affect it.

### Phase 3: UI Review — PASS (carried from cycle 1)

This cycle made no UI-affecting change (verified against the diff above). The cycle-1 Phase 3 results stand:
- `hel1861`, `hel1587` and `hel1744` e2e all green.
- MCP checks of the unhappy path showed no unexpected console errors.

I started no servers this cycle.

### Overall: FAIL

### Change Requests

1. **`CapabilityTokenNoLogSinkSpec.scala`, in the per-forced-request block (around lines 180-183): match each handler line's path exactly, not as a substring.**
   - For example, compute each line's path with `line.stripPrefix("Unhandled exception evaluating GET ").takeWhile(_ != '?')`, then use `handlerPaths.count(_ == p) should be >= reqs.size`.
   - Record a mutation in `mutation-runs.txt` showing it bites: make the two forced `panels` requests non-throwing (a wrong share token, query and header) and the guard must go red on `handler lines for /api/dashboards/<id>/panels`.

### Non-blocking Suggestions

- The OAuth-specific `exists(_.contains("/api/auth/google/callback"))` line is redundant once the exact path match is in place, but harmless.
