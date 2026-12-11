## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file or scripts/concertino/.concertino.env, never env-dump (env, printenv, set, export -p, /proc/*/environ); start servers only via start-servers.sh; never copy env files or trees containing them.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete test residue by exact id.
- [C4] jest 3 workers, Playwright 2 workers total (one batch at a time), sbt runs start with `nice -n 19 sbt -J-Xmx3g`.
- [C5] Bash timeout 600000; sbt testFull in shards that finish under it; no background run past the tool timeout.
- [C6] Budget exhausted means escalate stating what is done and what remains.
- [C7] Auditor merges only with gh pr merge --squash --match-head-commit <sha>, never --auto.
- [C8] No prod, no release, no concertino sync, no MCP deploy.
- [C9] No claude.ai session link in PR bodies or commits.
- [C10] Stop every server any sub-agent started by exact PID; leave no background watcher running.
- [C11] Known CI flakes per the driver list get ONE `gh run rerun --job <id>`; a permission refusal parks, never retried in another shape.
- [C12] Red first with mutations, full spec files; commit the red run as .txt before the implementation.
- [C13] Scratch in the main checkout's .concertino/scratch/HEL-2035/, never /tmp or the worktree (TMPDIR exception for hook runs only); no repo-tree copies (use git worktree add --detach).
- [C14] Lane-private DB helio_hel2035 (JDBC form with ?user=$USER or DB_USER), DATABASE_URL exported in the SAME command as start-servers.sh, Playwright, e2e cleanup and DB-touching jest; drop it at Delivery.
- [C15] Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- [C16] Separate Write/Edit calls per file edit (tasks.md checkboxes included); no python/perl/sed in-place edits; no pipes or redirects on test runs.
- [C17] Any file this PR creates or grows past ~400 lines is split in this PR; lint/scan findings fixed in this PR.
- [C18] Build order is the owner's: shared backend for all kinds, shared UI extraction, then pipelines end to end, then sources, then connectors.
- [C19] Re-check the highest Flyway V on origin/main after every merge from main and immediately before merge; renumber V158 if taken.
- [C20] Prove UI in the RUNNING app on YOUR dev port, both themes, 1280 and 390 px; check for an open dialog first; never touch another lane's port.

## 1. Backend: generic resource folders (all three kinds)

- [x] 1.1 Verify access facts (sources/connectors owner-only, pipeline grants, V134 grants, latest V) and note them in a commit message
- [x] 1.2 Add V158__resource_folders.sql per design D1/D2 and both tables to RlsPolicyGuardSpec rlsTables; verify Flyway migrates the lane DB and RlsPolicyGuardSpec passes
- [x] 1.3 Add FolderKind ADT, domain models, ResourceFolderRepository (withUserContext + owner_id predicate, joins under RLS); verify by ResourceFolderRlsSpec (NOBYPASSRLS)
- [x] 1.4 Add ResourceFolderService (validation, 404 rules, access per kind); verify by service spec
- [x] 1.5 Add protocol, ResourceFolderRoutes for three kinds, wire into ApiRoutesTree/CoreWiring; verify by ResourceFolderRoutesSpec per kind incl. route-collision checks and no source-fetch rate-limit charge
- [x] 1.6 Add schemas/folders/*.schema.json and shared-test-fixtures/resource-folders/ seam fixtures written by a backend seam spec; add ExistenceNotLeakedRows rows
- [x] 1.7 Document the routes in CLAUDE.md Key endpoints; verify schema-drift check passes

## 2. Frontend: shared folder layer

- [x] 2.1 Extract the dashboard folder group, move picker and create form into shared/folders (behaviour-preserving, own commit); verify existing dashboard folder tests pass unchanged
- [x] 2.2 Add drag to move in the shared layer and wire it in the dashboards list; verify by unit tests (red first)
- [x] 2.4 Update frontend/src/shared/README.md to list folders/ (and the existing motion/, session/)
- [x] 2.3 Add resourceFolderService + resourceFoldersSlice keyed by kind, sign-out reset; verify slice and seam-fixture service tests

## 3. Pipelines end to end

- [x] 3.1 Group PipelineListTable rows by folder with create/rename/delete/collapse, inline Move to, drag; verify by unit tests (red first) incl. sort-within-group and a viewer grantee row showing Move to with Share/Delete unchanged
- [x] 3.2 Replace the pipelines ScheduledContextList with a full foldered ResourceContextList keeping next-run meta, row ActionsMenu with Move to only, drag, reveal-once; verify by unit tests (keyboard Move to from a side-list row, drag onto a folder, collapse shared with the overview page)
- [x] 3.3 e2e: create folder, move by keyboard and drag, reload, delete folder unfiles, grantee sees pipeline unfiled, one move from the side list; both themes, 1280 and 390 (e2e/hel2035-resource-folders.spec.ts; the grantee check reads the API because the overview lists only the caller's own pipelines; the drag and side-list tests run at 1280 only, the themes are covered by the screenshot tests)

## 4. Sources end to end

- [x] 4.1 Group SourceListTable rows by folder (same controls); verify by unit tests (red first) incl. sort-within-group
- [x] 4.2 Sources context list becomes the foldered ResourceContextList with soonest-run meta and the same row controls; verify by unit tests (keyboard Move to, drag, shared collapse)
- [x] 4.3 e2e for sources: create, move, reload, collapse persists; both themes, 1280 and 390 (delete-unfiles is e2e-covered on pipelines and backend/jest-covered for sources)

## 5. Connectors end to end

- [x] 5.1 Group ConnectorsPage rows by folder, splitting ConnectorsPage so no file passes ~400 lines, Move to as an ActionsMenu item; verify by unit tests (red first) incl. sort-within-group and a keyboard test (open menu, Move to, pick folder)
- [x] 5.2 e2e for connectors: create, move, reload; both themes (screenshots), 1280 and 390 (collapse persistence is e2e-covered on sources and jest-covered for connectors)

## 6. Tests and wrap-up

- [x] 6.1 Remove ScheduledContextList if unused and update app-shell-rail tests/e2e that asserted Recent/Scheduled groups
- [x] 6.2 Full gates: lint, typecheck, format, jest, backend shards covering the new specs; record evidence (evidence/backend-testfull-shards.txt: all 12 shards green)
