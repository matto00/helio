## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `5e8a3641b79aacb4392eb0028f47fe9d06e02a76`. The base was resolved live with `resolve-review-base.sh`: `35977bf253442b2ff7df917942d29461479cc0fd`. The diff covers 62 files.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/paged-rest-early-stop-notice/HEL-1901`.

**Owner rulings, checked against `.concertino/runs/HEL-1901/events.jsonl` and `answer.json`:**
- keep-page-one;
- signal-gated detection;
- the wording and the clearing rule, approved as written.

`PagingEarlyStop.message` matches the approved texts. The "use the approved wording" test pins them.

The `has_more:false` veto and the rule that an inconclusive read neither sets nor clears are not separately recorded owner rulings, although the orchestrator brief said they were. Grepping events.jsonl for `veto` and `inconclusive` finds nothing. Both are design refinements recorded in design.md (D2, D3, D5), and both stay inside the rulings:
- The veto only removes warnings, so it reduces false positives.
- "Clears the next time a run reads that source without stopping early" reasonably excludes a read whose probe failed.

This is not a defect. The brief's claim was simply wrong.

**AC 1: both cases produce the notice in both places.**
- Detection happens only at the end of page one.
  - The clamp case uses `RestPagedFetch.pageOneEnded` → `RestPagination.probeUri` with one advisory probe, then `clampStop`.
  - The missing-path case uses `RestPagination.pathEarlyStop`, combining three-state `lookupPath` with `signalsMorePages`.
- Run record: the engine's RestSource branch records into the `PagingSink` (`InProcessPipelineEngine`). From there the path is `pagingStopFacts`, then `truncatedReadsToJson`, which writes the `pagingStops` key (succeeded and dry-run paths). `parseTruncationRecord` reads it back and recomposes the message.
- Source warning: V151 adds the columns. `applyPagingObservationsInternal` is called from `PipelineRunExecutor`. It uses `runFuture.andThen`, so it also fires on failure and blocked runs. A `paging_observed_at` guard applies to both set and clear. The repository maps the columns to `RestSource.pagingWarning`, and `RestSourceResponse.pagingWarning` exposes it.
- All column writes are column-targeted. I grepped the `.update(` sites in `DataSourceRepository`, and no full-row update can wipe the warning.

**Backend tests, re-run fresh by me.** I ran the full spec files:
- RestPagingEarlyStopSpec
- RestPagingEarlyStopRunSpec
- RestPagingWarningSpec
- RestPagingPreviewSpec
- PagingSeamSpec
- RestApiConnectorDriverPaginationSpec

Result: **89 succeeded, 0 failed**, with `sbt -J-Xmx3g`, `nice -n 19` and the lane DB. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1901/evidence/.concertino/scratch/HEL-1901/skeptic-final-backend.txt`.

These tests cover:
- both cases at run level (raw run-history JSON and raw source JSON);
- dry runs;
- join secondaries;
- the warning surviving a failed run;
- clearing, including after `pagination` is removed;
- inconclusive reads keeping the warning (404 probe, `maxRequests` 1, failed read);
- observation ordering in both directions;
- pre-field rows reading back absent;
- malformed values degrading only that field.

**Independent mutations.** These are my own, not the executor's list. I ran them in a detached scratch worktree at `5e8a3641b`, which I have since removed. The lane worktree was untouched.
- (a) `PipelineRunExecutor:290`: observations applied on `Success` only. This turned "should get the warning even when the run then fails" red, with `key not found: pagingWarning`.
- (b) `signalsMorePages` no longer treats a `false`-valued next key as "no signal". This turned "should be false for no key, or a null/false/empty next key" red.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1901/evidence/.concertino/scratch/HEL-1901/skeptic-mut.txt`.

**AC 3: false positives.** Each case below is a labelled GUARD at loop level, and most also at run level. The executor's M02/M04/M06/M10/M11 and my mutation (b) pair them with a mutation. I read the code paths myself:
- **Data fits on one page.** The probe returns no rows, so the read is Clean (page and offset styles).
- **Short final page after full pages.** The check runs only when `n == 1`, so later pages are never probed.
- **Server ignores the paging parameter.** The probe returns rows equal to page one, so the read is Clean.
- **Single-page API with no signal.** The `signalsMorePages` gate keeps it silent.
- **`has_more:false`.** The veto keeps it silent.
- **Present null or empty path.** `lookupPath` returns EmptyValue, a legitimate end, not a missing path.

**AC 2: red on main.** `red-run.txt` is committed in `e14c67829`, before the implementation commit `156822126`. It shows 6 behavioural assertion failures (request-count `size 1 instead of 2`, `key not found: pagingStops/pagingWarning`) and no compile errors. The guards pass on main, as expected.

**AC 4: schema contracts and seam.**
- `pipeline-run-record.schema.json` adds `pagingStops` and a `PagingStopResponse` def with `additionalProperties:false`.
- `data-source.schema.json` adds `pagingWarning` to the REST subtype.
- `PagingSeamSpec` writes the real service output through the route formatters. It asserts byte-equality with `shared-test-fixtures/paging/*.json` and validates both against the schemas.
- `RunHistory.pagingStops.test.tsx` and `SourcePagingWarning.test.tsx` parse those same files.
- `node scripts/check-schema-drift.mjs` is in sync.
- I re-ran the frontend tests for the changed UI (`RunHistory.pagingStops`, `SourcePagingWarning`, `TruncatedRowCountBadge`, `RunHistoryModal`): 5 suites, 38/38.

**Migration number.** `git ls-tree origin/main` shows V150 as the latest migration on current main (`b781a1939`), so V151 is still free.

**AC 5: UI, live on port 7333.** I started the servers with `start-servers.sh` on the lane DB with `ANTHROPIC_API_KEY` empty, and `assert-phase` passed. I registered a throwaway user and seeded the evaluator's facts under my own ids. Loopback egress is blocked, so a live clamped run is not drivable in dev; the specs above cover the real-run path. No dialogs were open, and the page was on port 7333 throughout.

Screenshots (persisted):
- Sources list, dark: `.../evidence/.concertino/scratch/HEL-1901/skp-shots/sources-list-a.png`. The "⚠ Stopped early" badge appears inline after the name, in the same treatment as the existing `⚠ Partial` badge. Nothing appears on the clean source, and a long name wraps cleanly.
- Source detail, dark (clamp) and light (missing path): `.../skp-shots/source-detail-dark.png` and `.../skp-shots/source-detail-light.png`. Each shows a warning-surface block with the badge, the full server message and a muted "Checked N ago". It reads well in both themes.
- Run history modal, light and dark: `.../skp-shots/run-history-light.png` and `.../skp-shots/run-history-dark.png`. A run with two stops shows one line per source. Runs recording `[]`, an absent field or `"garbage"` render nothing.

The new CSS uses only tokens: `--space-*`, `--text-xs`, `--app-warning-surface`, `--app-radius-sm` and `--app-text*`. The badge is the shared `WarningBadge` (icon plus text). I judge the result consistent with the existing truncation and warning family in both themes.

Console: two errors, a 404 on `/schedule` and a 500 on `/sample` for the fake seeded connector. Both are seed artifacts unrelated to this diff.

**Cleanup.**
- Servers stopped with `stop-servers.sh` (`STOPPED ports=7333,10240`).
- The test user was removed with `buildUserDeleteSql` by exact id. A verifying query shows 0 remaining seeded sources, pipelines or users.
- The scratch worktree was removed.

**Evidence-ordering note.** No conclusion in this report rests on file mtimes.

### Verdict: CONFIRM

### Non-blocking notes
- `PagingSeamSpec`'s doc comment names `pagingFixtures.test.ts`, which does not exist. The actual consumers are `RunHistory.pagingStops.test.tsx` and `SourcePagingWarning.test.tsx`. The seam is exercised at the service plus formatter layer, not over HTTP routes. That is adequate, because the list and history routes use the same `fromDomain` and `toJson`.
- The badge in the run-history line and in the detail panel uses the generic `PAGING_STOPPED_EARLY_LABEL` ("…returned fewer rows than it has"). For a `next_path_missing` stop that tooltip is slightly loose. The visible message beside it is exact.
- In the run-history modal, a run with several stops repeats the badge on every line and wraps it above the text. This is readable; one heading badge with a list under it would be tighter.
- Follow-up candidate, report only: relay `pagingStops` and `pagingWarning` through helio-mcp once HEL-1911 lands.
- Re-check V151 against main at merge time.
