## Standing Constraints

- [C1] Run constraints bind every sub-agent: never read/print any `.env` (only scripts may read `scripts/concertino/.concertino.env`); no env-dumping commands; never copy a worktree or env-bearing directory; quoted heredocs only (`<<'EOF'`); no pkill/pgrep/killall, exact PIDs only, servers via start-servers.sh/stop-servers.sh; jest 3 workers, Playwright 2 workers total, `sbt -J-Xmx3g`, `nice -n 19`; Bash timeout 600000 and sbt test shards small enough to finish under it; lane DB `jdbc:postgresql://localhost:5432/helio_hel1012` exported as `DATABASE_URL` (with `DB_USER=$USER`) in the same command as every server start, Playwright run, e2e cleanup, and DB-touching jest/hook run; scratch only under `/home/matt/Development/helio/.concertino/scratch/HEL-1012/` (TMPDIR for git hooks: `/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1012`); `cd frontend && nice -n 19 npm ci` before any jest/e2e; no prod, release, concertino sync or MCP deploy.
- [C2] Red first: commit the red run as `.txt` evidence under this change's `evidence/` before implementation code; every mutation in design D10 recorded with the test it turns red.
- [C3] Fix-in-PR: no already-over-400-line file may grow; no file may be grown past ~400 lines; split behaviour-preservingly in this PR.
- [C4] No new `1000` row-cap literal; no clamping anywhere; an out-of-range value is a loud 400 (writes) or a loud read failure (stored).
- [C5] If D4's measurement shows no safe body ceiling covering ~15 MB (or the 25,000-row ceiling itself peaks over 192 MB), stop and report the numbers; do not ship.

## 1. Measure (before implementation)

- [x] 1.1 Add `LargeReadHeapSpec` covering S1-S5 and S7, in-permit and post-release samples (design D4); record method and numbers in `measurements.md`.
- [x] 1.2 Apply the D4 decision rule; fix `MaxResponseBytesCeiling` and `LargeReadPermits`, or stop and report (C5).

## 1b. Value budget (owner ruling 2, design D11)

- [x] 1b.1 Probe the post-release retained heap (artefact vs defect); record in `measurements.md`.
- [x] 1b.2 Bounded streaming value-count scan; re-measure S1/S2/S5a/S5b/S7 under the budget; fix `MaxJsonValues` (all
  opt-in worst cases <= 192 MB, S1 admitted) or stop and report.

## 2. Red tests

- [x] 2.1 Write R1-R8 and R3b (design D10) against the planned API; run them; commit the red output as `evidence/red-*.txt`.

## 3. Read limits and config

- [x] 3.1 `SourceReadLimits` (D1); move `MaxRunRows` -> `DefaultRowCap`, repoint every reader, delete the old name.
- [x] 3.2 Domain/payload fields and validators (D2); write functions (`RestApiConfigPayload.toDomain`, `validateTuning`, new `SqlSourceConfigPayload.toDomainChecked`) run type+range; every write path
  enumerated and rejecting out-of-range values with `400`.
- [x] 3.3 Codec decode type-only; read-time range check fails loudly (D3).
- [x] 3.4 Assistant proposal tool schema and verified-config equality carry both fields (D2).

## 4. Body limit

- [x] 4.1 Per-source effective body limit through `RestRequestIssuer`, paged fetch and ephemeral paths (D6).
- [x] 4.2 Large-read permit pool, one per read, held across pages and retries until rows exist (D5).

## 5. Truncation reporting

- [x] 5.1 `rowCap` on `SourceReadStats`/`TruncatedRead`/`TruncatedReadResponse`; per-read notice; persisted key with
  legacy default; `rowCapNotice` at effective cap; `SourceSampleService` comment (D7).

## 6. Contracts, clients, docs

- [x] 6.1 JSON schemas (D9) and the seam test with a shared fixture read by helio-mcp.
- [x] 6.2 helio-mcp input schemas, every forwarder (D9) with a per-site forwarding test, and types; frontend types if the
  drift check requires.
- [x] 6.3 CLAUDE.md API-contract text.

## 7. Verify

- [x] 7.1 Mutations M1-M13 recorded (M3/M4 also on a secondary read); grep proof recorded.
- [x] 7.2 File-size table (before/after) in `files-modified.md` (C3).
- [x] 7.3 Affected backend spec files run in full (sharded under the timeout); helio-mcp and frontend tests for touched
  areas; lint/format/typecheck green.
