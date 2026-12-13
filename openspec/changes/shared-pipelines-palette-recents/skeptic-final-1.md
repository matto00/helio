## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 5ddeb1ae0e8d3c9c26eae3d09997a16e7840b139. The diff base was resolved live with resolve-review-base.sh as
dac1cf676, which is the origin/main tip, so main is already merged.

### What I verified (with evidence)

- **Spawn guard:** assert-cwd.sh printed `READY`.
- **Scope of the diff:** `git diff dac1cf676...HEAD` changes frontend code only: the palette search, recents, the
  recent-visit observer and listeners, and a new `refreshPipelineList` thunk with its reducers. There are no backend or
  schema changes. None are needed, because `getPipelines()` already sends `include=shared`
  (pipelineService.sharedList.test.ts:36).
- **File size:** no file this PR touches is over 400 lines. The largest is CommandPalette.recent.test.tsx at 394.
- **AC: shared pipelines are in search and Recent, marked "Shared":**
  - `selectPalettePipelines` (palettePipelines.ts) splits items into owned and shared, using the fail-closed
    `isSharedPipeline`.
  - Search (useResourceSearchActions.ts) and Recent (useRecentPaletteActions.ts) both render shared rows with the
    subtitle "Shared".
  - I ran e2e/hel2094-shared-pipelines-palette-recents.spec.ts myself: 5 of 5 passed. The spec gives one grantee both
    a viewer grant and an editor grant. It checks that each pipeline appears with "Shared" in Recent and in search, and
    that the owner's own row carries no marker.
- **AC: access is re-checked on every request:** useResourceIndexing.ts dispatches `refreshPipelineList()` on every
  open edge, with no condition. Shared rows show only once that read is fresh (`paletteReadFresh`). A stored entry
  never supplies a pipeline title; the live list does (useRecentPaletteActions.ts).
- **AC: a revoke drops the pipeline, including pre-revoke recents:**
  - A new listener (recentVisitsListeners.ts) calls `pruneMissing` on the current read's reconciled items.
  - The observer no longer records an id that is not in the live list.
  - The e2e spec revokes while the grantee is on the revoked pipeline's page. It then shows the row gone from Recent
    and search on the next open, with no reload, and polls `localStorage` until the id is removed. It covers both
    revokes, the second one reached through an in-app navigation to `/home` rather than a reload.
- **Red first, with mutations (my own runs):**
  - On HEAD, the palette and pipelines-state jest suites pass: 58 suites, 613 tests, 3 workers.
  - I made two mutations the executor did not, in a scratch detached worktree that I have since removed.
  - Mutation A removes the refresh-landing prune. It turns "prune listener (4.6) > a refresh omitting a stored
    pipeline id prunes it" red.
  - Mutation B removes the per-open `refreshPipelineList` dispatch. It turns five useResourceIndexing tests and the
    CommandPalette.recent shared-row test red.
  - The executor's M1 to M4 (mutation-checks.txt) cover reconcile, freshness, the live-list title and the prune list.
    I did not re-run those four.
  - red-run-e2e.txt records the e2e spec failing 5 of 5 against main.
- **Landing view matches the side list:** `resourceHref` sends a pipeline to `/pipelines/${id}`, the same route as
  PipelineListTable.tsx:152/197. The e2e spec asserts the URL after selecting a row.
- **No owner-only action reachable from the palette:** the registered palette actions (builtInActions.ts and
  CreateCommandActions) are navigation, theme, assistant, shortcuts and create. There is no pipeline rename, delete,
  share or schedule command. The e2e spec also searches "rename", "delete", "share" and "schedule" and finds no
  shared pipeline row.
- **The palette has no phone entry point (claim checked):** the only openers are GlobalCommandShortcuts (Ctrl/Cmd+K),
  PaletteSearchBox and the "+" in DashboardTabBar. Both of the last two live in DashboardTabBar, which its own doc
  comment says is "mounted by AppShell on the rail shell's dashboard view only". At 390 px the palette is therefore
  reachable only by the keyboard shortcut, which is how the spec opens it.
- **Visual judgment:** I viewed the screenshots myself after my e2e run.
  - The "Shared" marker is the same muted subtitle line the palette already uses for shared dashboards (HEL-1773).
  - It is legible in both themes and fits the 390 px dialog.
  - No hardcoded styling was added; this change contains no CSS.
  - Persisted evidence:
    - /home/matt/Development/helio/.concertino/runs/HEL-2094/evidence/e2e-evidence/HEL-2094/palette-recent-light-1280.png
    - /home/matt/Development/helio/.concertino/runs/HEL-2094/evidence/e2e-evidence/HEL-2094/palette-search-dark-1280.png
    - /home/matt/Development/helio/.concertino/runs/HEL-2094/evidence/e2e-evidence/HEL-2094/palette-recent-dark-390.png
    - /home/matt/Development/helio/.concertino/runs/HEL-2094/evidence/e2e-evidence/HEL-2094/palette-search-light-390.png
- **Environment:** I started the servers with start-servers.sh, with the lane DB `helio_hel2094` exported in the same
  command, and assert-phase reported `PASS servers`. Playwright ran with 2 workers. I stopped the servers with
  stop-servers.sh (`STOPPED`). The e2e cleanup deleted the 10 throwaway users.

### Verdict: CONFIRM

### Non-blocking notes

- **The owner ruling is not something I checked:** it is relayed by the driver. The only tool I had shows an issue's
  details but not its comments, so I could not read the Linear comment that records the ruling. The orchestrator or
  auditor should confirm the comment exists before merge.
- **Stale rename race (minor):** `refreshPipelineList.fulfilled` replaces `items` wholesale. A rename that resolves
  while the read is pending could briefly show the old name in the lists until the next read. This is the same
  wholesale replace `fetchPipelines.fulfilled` already does, so it is not new behaviour.
- **Untracked reports:** evaluation-1.md and evaluation-2.md are untracked in the worktree. Commit them with the
  change dir if the archive should keep them.
