## Standing Constraints

- [C1] Never read/print any .env file or dump the environment; start servers only via start-servers.sh.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs; stop servers with stop-servers.sh.
- [C4] jest 3 workers, Playwright 2 workers total, sbt -J-Xmx3g, nice -n 19.
- [C5] Bash timeout 600000; sbt testFull in shards that finish under it.
- [C12] Red first with mutations; commit red runs as .txt before implementation code.
- [C13] Scratch in the main checkout's .concertino/scratch/HEL-1923/; never /tmp (except hook TMPDIR).
- [C14] Lane DB helio_hel1923 (jdbc:postgresql://localhost:5432/helio_hel1923, DB_USER=$USER) exported in the same
  command as start-servers.sh, Playwright, jest and commit hooks; ANTHROPIC_API_KEY exported empty.

## 1. Tests (red first)

- [x] 1.1 Add `ConnectorCompletionStaleSessionApiSpec` per design.md D4; run it on unmodified main code; commit the red run as `evidence/red-1-backend.txt` (regression cases green, stale-cookie cases red with 401, not 403: every POST sends the CSRF header `X-Helio-Requested-With: 1`)
- [x] 1.2 Add `e2e/hel1923-completion-stale-session.spec.ts` per design.md D4; run against unmodified code; commit `evidence/red-2-e2e.txt` (form case red: lands on /login; `/home` regression case green)

## 2. Backend

- [x] 2.1 Add `AuthDirectives.completionIdentity` per design.md D2 (optionalAuthenticate/authenticate untouched); verify it compiles
- [x] 2.2 Mount completion routes in a non-consuming `pathPrefixTest("connectors" / "completion")` branch ahead of `optionalAuthenticate` per D3 and remove them from that branch; verify 1.1 goes green
- [x] 2.3 Update the stale mount comments (ConnectorCompletionRoutes scaladoc, ApiRoutes, connectorCompletionService.ts header) per D3; verify by grep

## 3. Verification

- [x] 3.1 Run mutations M1-M4 (design.md D5), each red on its named test; commit transcripts `evidence/mutation-M<n>-*.txt`
- [x] 3.2 Re-run `ConnectorCompletionLookupApiSpec`, `CompletionTokenNoLogSinkSpec`, `ConnectorCompletionServiceSpec`, the AuthDirectives/request-auth specs and 1.1 green; commit `evidence/green-backend.txt`
- [x] 3.3 Re-run 1.2 and `e2e/hel1010-completion-token-transport.spec.ts` green; commit `evidence/green-e2e.txt`
