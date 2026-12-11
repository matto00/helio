## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `fffb9a74775e407ab4b39f57231963c367f373d5`. The review base `595f6804e064a347b4f156887bf319a86d96b84d` was resolved live. The cycle-2 delta is commit `fffb9a747`, on top of `5cdde5482`, which cycle 1 already reviewed in full.

### Gates (my own fresh runs, in WORKTREE_PATH)

| Gate | Result |
| --- | --- |
| `npm ci` (C15), `npm run lint`, `npm run format:check`, `npm run typecheck` | PASS |
| `npm test` (3 workers, no pipe) | PASS: root 128 suites / 1309 tests; frontend 1153 suites / 11781 tests (cycle 1 had 11778; this cycle adds 3 tests) |
| `npm --prefix frontend run build` | PASS |
| Backend shard 11 of 12 (`HELIO_TEST_SHARD_COUNT=12`, no redirect) | PASS: 1725 succeeded, 0 failed, 1 canceled. `V119OwnerFkMigrationSpec` is now green. |
| Backend shards 0-10 | Not re-run. The only backend-relevant change this cycle is `docs/user-reference-inventory.md`, which only `V119OwnerFkMigrationSpec` reads, and that spec is in shard 11. Backend code is identical to cycle 1, when I ran shards 0-10 green myself. The executor's per-shard totals in `evidence/backend-testfull-shards.txt` match my cycle-1 numbers exactly (shard 11 has 1725 now). |
| `openspec validate resource-folders --strict` | valid |
| e2e `hel2035-resource-folders.spec.ts` and `hel2035-resource-folders-layout.spec.ts` (port 7467, lane DB, 2 workers) | PASS, 17 of 17. This closes the executor's disclosed gap: the main spec had not been re-run after the cycle-2 changes. |
| e2e `hel1574-shell-rail-rail-and-list.spec.ts` (edited in cycle 1) | PASS, 11 of 11 |

### Phase 1: Spec Review — PASS
- **Change Request 2 (grantee rows) is closed.** The spec scenario now says what really happens: lists show only the caller's own pipelines, and a grantee files a shared pipeline through the API only. Design D8 is corrected to match, and the jest case is relabelled as a guard that cites `listSummaries`. The added scenarios also check out. The MODIFIED app-shell-rail "Delete lives on the overview rows" delta matches an existing main-spec requirement name (`openspec/specs/app-shell-rail/spec.md:97`), so it is a well-formed MODIFIED delta. The keyboard side-list scenario is consistent with the implementation.
- Every acceptance criterion is still met. Tasks are consistent.

### Phase 2: Code Review — PASS
- **Change Request 1 is closed.** Two inventory rows were added, and shard 11 is green.
- **Change Request 3 is closed.** A folder-level error now renders in two places:
  - in `FolderedTableBodies`, as an extra row under the header;
  - in `FolderGroup`, through `InlineError`, wired from `ResourceContextList`.
  `setCollapsed` clears any stale error first. Folder ids and item ids are both UUIDs, so the shared `itemId` key cannot collide. The red evidence (`evidence/red-collapse-error.txt`) is a genuine behavioural red: the element is not found and the DOM shows the rollback. It is not a compile error.
- **Change Request 4 is closed.**
  - Pipelines: a `share-btn + share-btn` sibling rule.
  - Sources: their own `source-list-table__move-btn` class with a neutral hover, `--space-2` before Delete, `nowrap` on the cell, and the 44 px touch strip kept.
  - The layout e2e measures an 8 px gap across both themes, both widths and both tables.
  - I re-measured live on `/sources` at 1280: gap 8 px, same line.
- The whole `<tbody>` is now a drop target, matching the side list. A jest case and an e2e case both cover it.
- No new `any`, no dead code. Every token is a `--space-*` or `--app-*` value.

### Phase 3: UI Review — PASS
I ran this in the running app on port 7467, with servers started with the lane DB exported in the same command.
- **Failed collapse, live.** I forced the collapse PATCH to 404. The folder stayed expanded (it rolled back), and the server message "Folder not found" rendered inside the folder's body. The only console error was that induced 404.
- **Action-button gap:** 8 px, measured live.
- The other cycle-1 checks still hold: keyboard move, drag, reload persistence, connector collapse persistence, both themes at 1280 and 390. All 17 HEL-2035 e2e tests cover them, including the theme screenshots.

### Overall: PASS

### Non-blocking Suggestions
- The cycle-1 judgment items are carried to the skeptic:
  - At 390 px, the folder actions menu (rename, delete) sits off to the right in the horizontally scrolling table.
  - The "New folder" button is visibly smaller than the primary button beside it.
- Optional: `useFolderDrag` clears the drop highlight on `onDragLeave`. With the whole `<tbody>` as the target, moving between child rows fires leave and then over again. The highlight may flicker, but the drop itself is unaffected.

### Evaluator process notes
- **Shared browser slip.** At the start of my UI pass, the shared Playwright MCP browser was showing another lane's page (`http://localhost:7479/settings`, no dialog open). My check read that URL, and I still navigated away to port 7467. I made no request to port 7479 and changed nothing there. I left the browser on `about:blank`. The owner of the 7479 lane may need to re-open its page.
- **Servers.** I stopped them with stop-servers.sh and confirmed ports 7467 and 10374 are free.
- **Test residue.** The e2e runs deleted their own 29 throwaway users. My cycle-1 evaluation user remains in the lane DB, which is dropped at Delivery.
- **No pipes or redirects** on any test run this cycle. Every command finished inside the tool timeout.
