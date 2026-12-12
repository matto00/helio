## Standing Constraints

- [C1] Never read, cat, grep, source or print any .env file or scripts/concertino/.concertino.env; no env-dumping commands (env, printenv, set, export -p, /proc/*/environ). Start servers only via start-servers.sh; never copy env files or trees containing them.
- [C2] Quoted heredocs only (<<'EOF'). File edits via separate Write/Edit calls (tasks.md checkboxes too); no python/perl/sed in-place edits; no shell pipes or redirects on test runs.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete test residue by exact id.
- [C4] jest 3 workers, Playwright 2 workers total, sbt runs start with exactly `nice -n 19 sbt -J-Xmx3g`.
- [C5] Bash timeout 600000; sbt testFull in shards small enough to finish under it; no background run past the timeout.
- [C12] Red first with mutations, full spec files; commit the red run as .txt before implementation code.
- [C13] Scratch and tool output in the main checkout's .concertino/scratch/HEL-2083/ (TMPDIR exception for git hooks: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-2083); no repo-tree copies (use git worktree add --detach).
- [C14] Lane-private DB helio_hel2083 (DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel2083?user=$USER, verify what e2e/support/db.cjs accepts) exported in the SAME command as start-servers.sh, Playwright, e2e cleanup and DB-touching jest/hook runs.
- [C15] Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- [C16] Any file this PR creates or grows past ~400 lines is split in this PR; lint and scan findings are fixed in this PR.
- [C17] Shared Playwright MCP browser: check for an open dialog and that the page is on this lane's dev port (7515) before any UI result; never touch another lane's port.
- [C18] Stop every server, load generator and fixture server you start by exact PID before handing back.
- [C19] The ownership check uses the DASHBOARD OWNER's id, read from the stored dashboard (or the user a new dashboard is created for), never the caller's id or anything from the request.

## 1. Red tests (commit before implementation)

- [x] 1.1 Backend: strict decode cases for the image kind (valid, unknown fit, non-UUID/URL uploadId, unknown key, missing field) and the lenient-read case; verify red against main and commit the run as `red-run-1.txt` in the change dir.
- [x] 1.2 Backend: ownership cases per D2 call site (owner PATCH with own/foreign/missing upload, editor PATCH with own upload and with the stored canvas unchanged, import of own/foreign, duplicate, patch-set apply/rollback/undo, with duplicate/rollback/undo seeding a stored foreign-upload canvas directly in the DB), each asserting the fixed message, identical for foreign and missing, and that nothing was written; plus a viewer PATCH with an image canvas is `403` for an owner's, a foreign and a missing id (guard after the access decision); verify red and add to the red-run file.
- [x] 1.3 Backend: public background exact-key-set test per kind (image exposes exactly kind/uploadId/fit) and the seam spec extended to write `image.json` for owner, share-token and anonymous callers; verify red. Its proof is the D3 mutation (public encoder delegating to `DashboardCanvas.encode` plus an extra key on `Image`'s encode turns it red), recorded in `mutations.md`.
- [x] 1.4 Frontend: resolver unit tests for the image kind (always strong in both themes; adapted colours meet 4.5:1 against the scrim over #000 and #fff; numeric sweep of grey and saturated pixels proving the two-sample bound; a hostile or non-UUID id emits no image; with a non-empty mocked `API_BASE_URL` the emitted `--dashboard-canvas-image` is `${API_BASE_URL}/api/uploads/image/<id>`) and parser contract test over `image.json`; verify red.

## 2. Backend

- [x] 2.1 Add `DashboardCanvas.Image` with strict decode and encode; verify 1.1 green.
- [x] 2.2 Add `ImageUploadRepository.existsOwnedBy` (dashboard owner's user context, explicit owner predicate) and `DashboardCanvasUploadGuard`; wire it into every call site found by grep, recording each in `round-trips.md` (site, guard, test); verify 1.2 green and one mutation per row (guard call removed) turns that row red, recorded in `mutations.md`.
- [x] 2.3 Replace the public canvas encode with the allow-list encoder in `DashboardProtocol`; verify 1.3 green.
- [x] 2.4 Update `schemas/dashboards/dashboard-appearance.schema.json` (image branch) and the public panel list schema description; add `shared-test-fixtures/dashboard-background/image.json`; verify the schema-drift check and fixture validation pass.

## 3. Frontend

- [x] 3.1 Add `theme/dashboardCanvasImage.ts` and the image branch of the resolver and hook (D4, D5), plus the image rules in `App.dashboardCanvas.css` for the app and share hosts; verify 1.4 green and `dashboardCanvas.ts` stays under ~400 lines.
- [x] 3.2 Pinned/sticky cells on an image canvas use the opaque scrim composite over the theme background (D5); verify with a unit or CSS test.
- [x] 3.3 Enumerate out-of-panel text painted over the canvas in BOTH hosts (`.app-content` and `.public-dashboard-canvas`) and give each an opaque `--app-bg` backing on image canvases only (D5); list the sites in `round-trips.md`; assert the `contain` letterbox is `--app-bg`, not the user canvas style.
- [x] 3.4 Editor: Image kind in `DashboardBackgroundKindPicker`, new `DashboardImageBackgroundEditor.tsx` (upload, preview, Cover/Contain), owner-only upload control with the editor-grantee copy (D6); preview and cancel keep the canvas; verify with component tests.
- [x] 3.5 Share viewer parser accepts the image canvas (with the UUID guard) and paints it; verify with the contract test over `image.json`.
- [x] 3.6 DESIGN.md: amend the HEL-2029 scrim carve-out for image backgrounds and the out-of-panel backing; verify the doc diff.

## 4. End-to-end proof

- [x] 4.1 e2e spec(s), kept fast: owner uploads an image, chooses cover then contain, reload keeps it; share-token and anonymous public viewers see it painted via `/api/uploads/image/:id`; an editor sees the owner-only copy. Verify green with 2 Playwright workers.
- [x] 4.2 e2e readability: a near-black and a near-white image, light and dark theme, 1280 and 390 px: scrim present, markdown/table/chart body, muted and tone text and out-of-panel text meet 4.5:1 against sampled pixels; pinned-cell band measured and recorded in design.md D5. Mutation: removing the image scrim rule turns it red (recorded in `mutations.md`).
- [x] 4.3 Screenshots at 1280 and 390 px, both themes, light and dark image, saved as evidence for the evaluator's visual cohesion check against DESIGN.md.

## 5. Gates

- [x] 5.1 Backend shards of `nice -n 19 sbt -J-Xmx3g testFull` touching dashboards, patch-sets, uploads and the seam green; frontend lint, typecheck, format check and jest green; record results.
- [x] 5.2 Merge origin/main before the final gate and re-run the affected gates.
