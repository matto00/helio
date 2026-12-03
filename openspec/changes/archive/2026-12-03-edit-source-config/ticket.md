# HEL-1907: Edit a REST source's config (including pagination) after it is created

## Description

Once a REST source has been created, its config cannot be changed. `PATCH /api/data-sources/:id` accepts only a name, and the only edit UI is rename. So a user who forgets pagination, or gets a field wrong, must delete the source and create it again.

This needs its own design before anyone builds it:

- Should a REST source's config be editable at all, and which fields?
- What happens to the inferred schema when the URL or pagination changes?
- What happens to pipelines that already read the source?

## Acceptance criteria

- A decision on the questions above is recorded in the design.
- The API and the source detail UI support the agreed edits, with validation that matches create.
- A source without pagination stays without it after an unrelated edit.

### Folded in from HEL-1962 (owner ruling 2026-12-03)

- The owner of a rest_api or sql source can change `rowCap`, and of a REST source `maxResponseBytes`, on an existing source. An unset value falls back to the default.
- Validation matches create: out of range or the wrong type is a 400 naming the field, never clamped. `SourceReadLimits` stays the single source of truth for the bounds.
- The next run uses the new values. State which surfaces change (UI, helio-mcp).
- Access is owner-only, as with other source writes.

HEL-1962 is marked a duplicate of this ticket; deliver both in one PR and close only HEL-1907.

## Driver brief (claims to verify, binding constraints)

- Design first: the three questions above are raised as a design escalation with options and a recommendation each; nothing is built before the answer.
- Validation is the same code as create (REST config incl. pagination HEL-1013 and rateLimit HEL-597; rowCap/maxResponseBytes HEL-1012). Reuse the create validators; no parallel validator. 400 naming the field, never clamped. An edit never drops a config key the request did not name.
- Security: owner-only, matching the existing source-write routes (grantee/stranger gets the unknown-id response). An edited URL goes through the same egress guard as create. Secrets in config (headers, SQL credentials, connector credentials) are never echoed in any response or log; match the create path.
- Contract: update schemas/ and openspec in the same PR, plus CLAUDE.md "Key endpoints" (the route line, and the HEL-1012 line "There is no config update route ..." which becomes false). Add a client-body vs server-accepted-shape seam test.
- Surfaces: the source detail UI (DESIGN.md binding; visual check against the running app in both themes) and helio-mcp if it exposes source settings. No MCP deploy.
- Red first with mutations; commit the red run as .txt before implementation. Every created or grown file stays under ~400 lines (split in this PR).

## Standing constraints from the driver (C1-C14)

- C1: never read/cat/grep/source/print any .env file (incl. scripts/concertino/.concertino.env); no env-dumping commands; no copying env-containing trees. Start servers only via start-servers.sh (e2e:prod-build exception: stop-servers.sh, then `DEV_PORT=<dev> BACKEND_PORT=<backend> scripts/e2e-backend.sh lane-start` with lane DATABASE_URL, DB_USER=$USER, ANTHROPIC_API_KEY empty, then stop-servers.sh).
- Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- C2: quoted heredocs only (<<'EOF').
- C3: no pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete test residue by exact id (buildUserDeleteSql).
- C4: jest 3 workers, Playwright 2 workers total (never two batches at once), sbt -J-Xmx3g, nice -n 19.
- C5: Bash timeout 600000; sbt testFull in shards small enough to finish under it; no background runs past the tool timeout.
- C6: budget exhausted means escalate.
- C7: the auditor merges only with `gh pr merge --squash --match-head-commit <sha>`, never --auto.
- C8: no prod, no release, no concertino sync, no MCP deploy.
- C9: no claude.ai session link in PR bodies or commits.
- C10: cleanup from the main checkout; stop every started server by exact PID; no background watcher left running.
- C11: known flakes list (see driver brief); an unrelated CI failure gets one `gh run rerun --job <id>`, named in the PR; a second parks. A permission-system refusal is never retried or worked around.
- C12: red first, with mutations; full spec files; commit red output as .txt before implementation.
- C13: all scratch in the MAIN checkout's .concertino/scratch/HEL-1907/ (never /tmp, never in the worktree); TMPDIR for git hooks / test-gate-in-isolation.sh = /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1907. No whole-tree copies into scratch; use `git worktree add --detach`.
- C14: lane-private DB `helio_hel1907` (JDBC form `jdbc:postgresql://localhost:5432/helio_hel1907`, DB_USER=$USER); exported in the SAME command as start-servers.sh, Playwright, e2e cleanup and DB-touching jest/hook runs. Drop at Delivery.
- Shared Playwright MCP browser: check for open dialogs and that the page is on this lane's dev port; never touch another lane's port.
- Follow-ups go through follow-up triage, never filed directly. Lint/scan/file-length findings are fixed in this PR. Never write the file-length cleanup epic's ticket id anywhere.
- Executor: separate Write/Edit calls for file edits; no compound in-place edits; no output redirected into the change dir.
- e2e and the model key: insight/ask specs need a keyless backend (C1 exception).
