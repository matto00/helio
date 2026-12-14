## Standing Constraints

- [C1] Never read, cat, grep, source or print any .env file or scripts/concertino/.concertino.env; no env-dumping commands; never read /proc/*/environ.
- [C2] Quoted heredocs only (<<'EOF'); file edits by separate Write/Edit calls; no python/perl/sed in-place edits; no pipes/redirects on test runs.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; stop any fake server/loop you start before handing back.
- [C4] jest 3 workers, Playwright 2 workers total, sbt as `nice -n 19 sbt -J-Xmx3g`; Bash timeout 600000; sbt shards small enough to finish.
- [C5] Lane DB helio_hel2038 (jdbc:postgresql://localhost:5432/helio_hel2038?user=$USER) exported in the same command as start-servers.sh, Playwright, e2e cleanup and DB-touching jest/hooks.
- [C6] No real billed model call in any test or probe: fake/slowed transport or Playwright stubs only.
- [C7] Red first: commit the red runs (as .txt) before implementation code; mutation-check each new guard.
- [C8] No infra/, deploy workflow, Cloud Run, prod, release or concertino sync change; route timeout stays under 300 s.
- [C9] Scratch only in /home/matt/Development/helio/.concertino/scratch/HEL-2038/; no repo-tree copies; any file this change creates or grows past ~400 lines is split.
- [C10] Guards unchanged: tier gate, beta daily limit (a recovered turn counts once), web-search budget, rate limit, hop budget.
- [C11] The converse timeout body is one wire contract: schema + shared fixture read by both the backend spec and the jest tests.

## 1. Reproduce and red (first)

- [x] 1.1 Cause probe: real-socket harness, real default config, fake 25 s turn; record status, headers, body as evidence
- [x] 1.2 Backend red spec (design D8 a-d) on the unchanged code; commit the red run as .txt
- [x] 1.3 Jest red tests (recovery, thunk/slice, composer per design D8); commit the red run as .txt
- [x] 1.4 Playwright red spec e2e/hel2038-converse-cutoff-recovery.spec.ts (composer, palette, 503 body); commit red as .txt

## 2. Backend

- [x] 2.1 `converseRequestTimeout` (270 s default) and `corsSettings` threaded ApiRoutes -> ApiRoutesTree -> AssistantConversationRoutes
- [x] 2.2 Converse-only `withRequestTimeout` with the `ConverseTimeoutResponse` 503 handler and CORS helper (design D3)
- [x] 2.3 Set `pekko.http.server.idle-timeout = 300 s` in application.conf with a HEL-2038 comment (design D2)
- [x] 2.4 Schema schemas/assistant/converse-timeout-response.schema.json and fixture shared-test-fixtures/converse-timeout/response.json

## 3. Frontend

- [x] 3.1 New `converseRecovery.ts` (isCutOff, awaitSavedTurn with epoch/401/403/404 stops, injectable clock/sleep)
- [x] 3.2 Converse thunk: recovery, coded rejections, `converseRecoveryStarted`; `fulfilled` guarded by meta.arg.id
- [x] 3.3 Slice `converseInFlight` keyed by conversation id; composer busy/working state derived from it (both send paths)
- [x] 3.4 `composerErrorMessage` copy per code plus the "Network Error" backstop (design D7)

## 4. Tests

- [x] 4.1 Backend spec green; mutations (no CORS headers; no per-route timeout; idle-timeout reverted) shown red
- [x] 4.2 Jest green; mutations (single reconcile fetch; unguarded fulfilled; global in-flight flag) shown red
- [x] 4.3 Playwright spec green on the lane servers, exactly one converse request asserted per case
- [x] 4.4 Full gates: lint, typecheck, format, jest, the affected sbt shards, schema checks, openspec validate
