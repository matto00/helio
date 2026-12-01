## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (including .concertino.env), never run env-dumping commands, never copy env-bearing trees; start servers only via start-servers.sh.
- [C2] Quoted heredocs only (<<'EOF'), even when the body looks harmless.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete test residue by exact id.
- [C4] jest 3 workers, Playwright 2 workers total, sbt -J-Xmx3g, nice -n 19.
- [C5] Bash timeout 600000; sbt testFull in shards that finish under it; no background run past the tool timeout.
- [C6] Budget exhausted means escalate; behaviour differences found become escalations, never silent fixes.
- [C8] No prod, no release, no concertino sync, no MCP deploy; no live model call (ANTHROPIC_API_KEY exported empty).
- [C12] Red first with mutations; full spec files; commit the red run as .txt before implementation; mutations never committed.
- [C13] Scratch and tool output only in /home/matt/Development/helio/.concertino/scratch/HEL-1914/ (TMPDIR for git hooks: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1914).
- [C14] Lane-private DB helio_hel1914 (DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1914, DB_USER=$USER) exported in the same command for every server/DB-touching run; never the shared helio DB; never migrate it from a mutated V150.
- [C15] Race specs, ExistenceNotLeakedRoutesSpec and RLS specs stay byte-for-byte unedited (RaceDashboardGuard too); V150 is never edited in a commit.

### Tests (baseline and red, before any code change)

- [x] 1.1 Enumerate every spec referencing DashboardWriteGuard/DashboardWriteSite/DashboardWriteAccess/helio_dashboard_write_access plus all *RlsSpec*; write the list to evidence
- [x] 1.2 Baseline run of the D4 list on unmodified code; record per-file counts as .txt evidence
- [x] 1.3 Red-first: apply M1 to V150 on unmodified code, run DashboardWriteGrantRaceSpec (expect HEL-1889 downgrade tests GREEN = sites not on function); revert; commit the run as .txt

### Backend

- [x] 2.1 DashboardWriteAccess: function-backed currentAction/requireAction; delete Slick predicate, *Definer names, unused vals/imports; update scaladoc
- [x] 2.2 DashboardWriteGuard.Enforced: every site calls DashboardWriteAccess.requireAction; update scaladoc on guard and DashboardWriteSite
- [x] 2.3 Confirm no remaining reference to requireActionDefiner/currentActionDefiner anywhere in backend/src

### Tests

- [x] 3.1 Rename DashboardWriteAccessParitySpec to DashboardWriteAccessSpec as a direct six-state test per design D3
- [x] 3.2 After run of the D4 list; same per-file counts as baseline; record as .txt evidence
- [x] 3.3 Mutations M1-M4 per design D5 against unedited specs; record outcomes; revert; git status clean
- [x] 3.4 Full sbt testFull in shards, Scala quality check, pre-commit gates; record
