## Standing Constraints

- [C1] Any database grant, ownership or ACL claim is proven by a spec that runs Flyway as a non-superuser NOBYPASSRLS role, never by analogy to an earlier migration (skeptic-design-1 CR1/CR2).

## Lane constraints (driver, binding on every agent)

- C1: never read/cat/grep/source/print any .env file (backend/.env, frontend/.env, infra/.env.deploy, scripts/concertino/.concertino.env included); no env-dumping commands (env, printenv, set, export -p, /proc/*/environ); never copy a directory containing an env file. Start servers only via start-servers.sh.
- C2: quoted heredocs only (<<'EOF').
- C3: no pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete test residue by exact id.
- C4: jest 3 workers, Playwright 2 workers total, sbt -J-Xmx3g, nice -n 19.
- C5: Bash timeout 600000; sbt testFull in shards small enough to finish under it; never a background run past the tool timeout.
- C12: red first, with mutations; full spec files. Commit the red run (as .txt) before implementation code.
- C13: scratch in /home/matt/Development/helio/.concertino/scratch/HEL-1898/ only; TMPDIR=/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1898 only for git hooks / test-gate-in-isolation.sh; evidence a follow-up must reference in /home/matt/Development/helio/.concertino/runs/HEL-1898/evidence/.
- C14: lane-private DB helio_hel1898 (JDBC form jdbc:postgresql://localhost:5432/helio_hel1898 for the backend; DB_USER=$USER) exported in the SAME command as start-servers.sh, Playwright, e2e cleanup and any DB-touching hook run; ANTHROPIC_API_KEY exported empty for any backend.
- Avoid HEL-1163 (helio-mcp/src/httpClient.ts) and HEL-1900 (proposal/assistant REST pagination models, helio-mcp zod) files.
- No prod, no release, no concertino sync, no MCP deploy. Never `git commit -n` unless stated in the PR.

## 1. GUARDs on main (green before any change)

- [x] 1.1 Read HEL-1889's `DashboardWriteGrantRaceSpec`, `DashboardWriteGuardRoutesSpec`, `RaceDashboardGuard`, `FormSubmitEditorRlsSpec`, and `MISTAKES.md`
- [x] 1.2 GUARD specs through the real routes (status + body), private and public dashboard, revoke-first and downgrade-first, owner and unchanged-editor happy paths: D7 PATCH, D7 `/update`, D8 auto-layout, D9 JSON, D9 keyed, D9 file-attached; committed-revoke keyed resend (D-4); patch-set dashboard update by an editor
- [x] 1.3 GUARD under the NOBYPASSRLS harness: second editor submits an editor-owned form (appended); editor PATCH lands
- [x] 1.4 If any GUARD contradicts design.md D-5's mapping: STOP and escalate with options

## 2. Red-first race tests

- [x] 2.1 Red-phase seam (mirrors HEL-1889 tasks 2.1-2.2): add the three `DashboardWriteSite`s and the minimal harness extension; place the guard calls at their FINAL D-3/D-4 positions (first statement of `writeFields`'s attempt transaction with `actor`/`site` threaded through `DashboardService.update` → `applyUpdate` and `AutoLayoutService`; in `appendBuiltRowAction` after `lockSource` and before the schema read and replay lookup; `DataSourceRepository`'s guard constructor parameter; `dashboardId` threaded through `appendFormRow` from `PanelService.submitForm` and `PanelFormFileSubmission`); fix the existing direct callers per D-7. `DashboardWriteGuard.Enforced` dispatches per site: the six HEL-1889 sites keep `requireAction`; the three new sites are a no-op (`DBIO.successful(())`) until 3.1 wires `requireActionDefiner` (V150 does not exist yet). This stub is exactly mutation M1; reuse it. Production behaviour is unchanged (guard calls placed, new sites no-op).
- [x] 2.2 Race specs per design.md D-7 (revoke, downgrade, public; D9 lock probe; CAS-retry re-check D7/D8; keyed resend race; file-attached race; D9 dashboard-DELETE race; RLS-harness race; D7 RLS race; parity spec; V150 migration spec as non-superuser)
- [x] 2.3 Run them against the 2.1 seam (production behaviour unchanged): record the red run and commit it as .txt in the change dir before implementation. Expected red reason for EVERY race test: the racer FIRED and the write landed (unkeyed/file-attached D9 DELETE race: `200` with a new row; keyed D9 DELETE race: `500`, no row; CAS-retry: attempt 2's racer fired and the stored layout equals the editor's, not the racer's); every D9 lock probe already reports `55P03`. No race test may be red only because its racer did not fire (that is reserved for mutation M10). The parity and V150 migration specs are red because the function does not exist. Any test red for another reason is fixed before 3.x. The parity and V150 specs call the SQL function through raw SQL (a runtime "function does not exist" red), never `currentActionDefiner` before 3.1, so the red run compiles (skeptic-design-6 note). When M1 is recorded in 4.1, state that it is the 2.1 no-op stub form.

## 3. Implementation

- [x] 3.1 `V150__dashboard_write_access_fn.sql` (V129/V137 bracket, REVOKE FROM PUBLIC, EXECUTE to current_user before the re-own); `DashboardWriteAccess.currentActionDefiner` / `requireActionDefiner`; `Enforced` dispatch
- [x] 3.2 `writeFields(actor, site)` guard-first per attempt; `DashboardWriteResult.AccessRefused`; mapping in `DashboardWrites` and `AutoLayoutService`
- [x] 3.3 `DataSourceRepository` guard param; `appendBuiltRowAction` guard after `lockSource`, before schema read and replay lookup; `appendFormRow(dashboardId)` mapping; thread `panel.dashboardId` from `PanelService.submitForm` and `PanelFormFileSubmission`; `Main.scala` wiring
- [x] 3.4 Race specs green; GUARDs still green

## 4. Mutations and full runs

- [x] 4.1 Mutations M1-M3, M5-M12 (design.md D-7), each red output recorded in `.concertino/runs/HEL-1898/evidence/mutations/`, then reverted
- [x] 4.2 Patch-set refusal outcome recorded in `.concertino/runs/HEL-1898/evidence/patchset-refusal-outcomes.txt`
- [x] 4.3 Full spec files listed in design.md D-7 (sharded sbt), including `ExistenceNotLeakedRoutesSpec` and Flyway/migration specs
- [x] 4.4 Write `files-modified.md`; commit
