## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (backend/.env, frontend/.env, infra/.env.deploy, scripts/concertino/.concertino.env included) or run env-dumping commands (env, printenv, set, export -p, /proc/*/environ); never copy a directory containing one. Start servers only via start-servers.sh with DATABASE_URL exported in the SAME command.
- [C2] Quoted heredocs only (<<'EOF'); file edits via separate Write/Edit calls (tasks.md checkboxes included); no python/sed in-place edits, no output redirected into the change dir.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete DB residue by exact id.
- [C4] Resource caps: jest 3 workers, Playwright 2 workers total, sbt runs start with exactly `nice -n 19 sbt -J-Xmx3g` and no shell redirect.
- [C5] Bash timeout 600000; sbt test runs in shards that finish under it; never a background run past the tool timeout.
- [C6] Red first: write the failing tests, run them, and COMMIT the red output as .txt before implementation code; mutation-check every guard (deleting the gate must turn the injection test red).
- [C7] Scratch and tool output only in /home/matt/Development/helio/.concertino/scratch/HEL-1862/ (never /tmp, never inside the worktree); TMPDIR for git-hook runs is /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1862.
- [C8] Lane DB only: DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1862?user=$USER for every DB-touching run (sbt, jest, hooks, servers, e2e).
- [C9] No live model calls, never handle ANTHROPIC_API_KEY; tests use scripted transports only.
- [C10] Do not edit HEL-1863's files (AskAccess, ask routes, dashboard read paths) or HEL-1987's (SourceReadLimits, SQL/REST read paths); if one is needed, park and report.
- [C11] Any file this change creates or grows past ~400 lines is split in this change (AssistantToolExecutor.scala is 350 today: put the gate in its own file).
- [C12] A permission refusal parks; never retry it in another shape.

## 1. Red tests

- [x] 1.1 Write `HostKeySpec` (design D6: case, one trailing dot, IDN to punycode under STD3, IPv6 bracketed/bare/compressed and zone-id refused, IPv4, LDH rule, suffix/substring look-alikes not equal, no DNS lookup for an unresolvable name) and `UserTypedHostsSpec` (design D5: only user-role Text blocks and the new message count; ToolResult blocks in user turns, assistant turns and ServerToolResult blocks never count; a Unicode `https://Bücher.example/` yields `xn--bcher-kva.example:443`; userinfo dropped; http→80 only, https→443 only, SQL schemes→dialect default, bare host→80/443/5432/3306, explicit port→that port only). Run them and verify they fail for the right reason.
- [x] 1.2 Write `AssistantConnectionGateSpec` / executor-level tests: saved REST url host admitted (case and trailing-dot variants); owned connector admitted, compared as a parsed UUID; another user's (shared) connector/source not admitted; typed host admitted; tool-result-only host refused with the D1 refusal text and zero `testRest`/`testSql` calls; refused config never verifies a later `propose_pipeline`; REST refusals for `https://attacker%2Eexample.net/`, a relative url, userinfo, a non-http(s) scheme, a non-ASCII host, a `Host` header; a different port refused; SQL refusals for `db.example.com:5432,attacker.net`, `attacker.net/db?socketFactory=x&`, `address=(host=attacker.net)(port=3306)`, a full-width-dot host, a soft-hyphen host, an IPv6 literal with a zone id, a bare (unbracketed) IPv6 literal, while a bracketed IPv6 literal matches its saved form (REST: bracketed and compressed/uncompressed forms of the same address match); SQL port mismatch refused; connectorId endpoints `@attacker.net`, `.attacker.net`, `//attacker.net/x`, `http://attacker.net/` keep the base authority (pin `joinUrl`); a refusal for an unparseable target says "an unrecognised host" and echoes nothing raw. Verify red.
- [x] 1.3 Write `SavedHostLookup` tests on the lane DB: more `rest_api`/`sql` sources than one `Page.MaxLimit` page, the last one's host is returned; a source and connector owned by another user (shared with the caller) are not; an undecodable config contributes nothing. Verify red.
- [x] 1.4 Write the end-to-end injection spec (design D8) with `FakeToolTransport`: same-turn injection and cross-turn injection each → zero `testRest`/`testSql` calls and a refusal tool_result; control (host in the user's message) → exactly one call. Verify red.
- [x] 1.5 Write the D9 stop-message tests: three refusals → the fixed sentence, not containing the host; mixed failures never quote a refusal as the last error. Verify red.
- [x] 1.6 Extend `AssistantSystemPromptSpec` to require the untrusted-content section and the `test_connection` host rule. Verify red.
- [x] 1.6a Design-gate round 2 notes (skeptic-design-2.md), folded in: pin IDNA2003 deviation behaviour (`faß.de`) in `HostKeySpec`; for SQL admit only a BRACKETED IPv6 literal (a bare one is refused, pinned by a test) since `buildJdbcUrl` would emit an ambiguous `host:port`; build 1.3's more-than-one-page test on `sql` sources and connectors (stored `rest_api` sources carry a connectorId, a saved REST host arrives via the connector); give new constructor parameters a fail-closed empty default so unrelated construction sites keep compiling; never log a decoded source row (it carries SQL passwords); the D8 spec stubs `WorkspaceSearchService.getResource` with Mockito.
- [x] 1.7 Commit the red run output as .txt evidence before any implementation code.

## 2. Implementation

- [x] 2.1 Add `HostKey` canonicalisation (design D6) in its own file under `services/assistant/`; verify 1.1's HostKey cases pass.
- [x] 2.2 Add `UserTypedHosts` (design D5); verify 1.1's cases pass.
- [x] 2.3 Add the unpaged owner-scoped projection query in a NEW file under `infrastructure/persistence/sources/` and `SavedHostLookup` (design D4); wire it in `api/ApiRoutesServiceWiring.scala` and through `AssistantService`; verify 1.3 passes and the wiring file stays under ~400 lines.
- [x] 2.4 Add `AssistantConnectionGate` (design D1-D3) and call it from `executeTestConnection` before `testRest`/`testSql`, lazily memoising the saved set per turn and failing closed on lookup failure; verify 1.2 and 1.4 pass.
- [x] 2.5 Add the refusal category and fixed stop sentence to `AssistantStopMessages` (design D9); verify 1.5 passes.
- [x] 2.6 Add the untrusted-content section and host rule to `AssistantSystemPrompt` and the matching sentence to the `test_connection` description (design D7); regenerate `src/test/resources/assistant/proposal-tool-schemas-golden.json` deliberately and record the diff for the PR; verify 1.6 and `AssistantProposalToolSchemasGoldenSpec` pass.
- [x] 2.7 Give every existing spec that calls `test_connection` an approved host without weakening any assertion (design "Existing tests that change": `AssistantToolExecutorGateSpec`, `AssistantToolExecutorSpec`, `AssistantToolExecutorRemoteErrorCapSpec`, `AssistantServiceFailureBudgetSpec`, `AssistantServicePromptHistorySpec`, `AssistantTelemetrySpec`, `ProposalRestPaginationCarryoverSpec`, the two support constructors); list each change and any other spec that turned red in `files-modified.md`; verify each passes.

## 3. Verification

- [x] 3.1 Mutation checks: remove the gate call, make typed-host extraction include ToolResult blocks, make matching suffix-based, drop the owner filter; each must turn a named test red. Record the results as evidence.
- [x] 3.2 Run the full assistant test package and the sources/connection-test specs on the lane DB in shards under the timeout, plus backend lint/format; record results.
- [x] 3.3 Confirm no file created or grown past ~400 lines (`wc -l` on every touched file) and write `files-modified.md`.

## 4. Final-gate round 1 (skeptic-final-1.md): propose_patch_set fetches

- [x] 4.1 Verify the skeptic's trace: with the new check removed, a scripted `propose_patch_set` pipeline create with an inline rest or sql root invokes `dryRunRestSchema`/`dryRunSqlSchema` on the real `PatchSetPreviewService` (red, `mutation-results-cycle3.txt`).
- [x] 4.2 Audit every assistant tool for live fetches and record the table and the correction in design.md (D10, Context).
- [x] 4.3 Add `AssistantPatchSetGate` (own file) and call it in `executeProposePatchSet` before `preview`; a refusal counts as a propose validation failure.
- [x] 4.4 `AssistantPatchSetInjectionSpec`: rest and sql injected cases (zero fetches, refusal) and rest and sql controls (verified root previews, one fetch).
- [x] 4.5 Add the "every source fetch" requirement and scenarios to the spec delta; `openspec validate gate-assistant-test-connection --type change` passes.
