# Changed files (HEL-2284)

This ticket's own code is complete at 1997cc659. **Full backend suites run for this branch: 2**, each in 6 shards through
`gate-run.sh`: on 1997cc659 (`full-0` to `full-5`, task 6.1) and on the combined batch code 156517170 (`batch-full-0` to
`batch-full-5`, asked for before the PR). No hook was bypassed. Live buckets were not tested: every test uses the in-process fake
buckets.

## Production

- `backend/src/main/scala/com/helio/domain/connectors/ObjectStorageDriverCore.scala`: one-file inference and preview read the row cap (D1)
- `backend/src/main/scala/com/helio/domain/connectors/MultiObjectMessages.scala`: the one-file row-cap notice (D2)
- `backend/src/main/scala/com/helio/domain/connectors/ObjectRowUnion.scala`: `unionLimit` replaced by the file wording
- `backend/src/main/scala/com/helio/domain/connectors/GcsConnectorDriver.scala`: doc comment
- `backend/src/main/scala/com/helio/domain/connectors/S3ConnectorDriver.scala`: doc comment
- `backend/src/main/scala/com/helio/domain/engine/FileSourceMessages.scala`: new, the file wording of the refusals (D4)
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala`: `isLimitError` knows the new texts (still 398 lines)
- `backend/src/main/scala/com/helio/domain/engine/SchemaReadLimits.scala`: `TooWideMessage` fits any source kind (D4)
- `backend/src/main/scala/com/helio/domain/engine/SchemaInferenceEngine.scala`: a column already text is not typed again (D7)
- `backend/src/main/scala/com/helio/domain/engine/EngineSourceLoadOps.scala`: the `gcs` and `s3` run use the file wording
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetSourceStates.scala`: too-wide wording for a `gcs` or `s3` source
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceRequestModels.scala`: doc comment on `readNotice`

## Docs and descriptions

- `backend/src/main/scala/com/helio/domain/connectors/README.md`: rows read by preview and inference; refusal wording
- `.claude/skills/helio-api-contract/SKILL.md`: one-object rows read, the notice, the refusals
- `schemas/sources/create-source-response.schema.json`: `readNotice` description
- `helio-mcp/src/apiTypes/sources.ts`: `readNotice` comment

## Tests

- `backend/src/test/scala/com/helio/services/sources/ObjectRowWindowBehaviours.scala`: new, mixed into both preview-column specs
- `backend/src/test/scala/com/helio/services/sources/ParquetRowFiles.scala`: new, builds the Parquet shapes no fixture holds
- `backend/src/test/scala/com/helio/services/sources/ObjectPreviewColumnsSpec.scala`: see below
- `backend/src/test/scala/com/helio/services/sources/ObjectSourceServiceFixture.scala`: the Parquet child gets the test class path
- `backend/src/test/scala/com/helio/domain/connectors/MultiObjectHarness.scala`: a fake object can hold bytes
- `backend/src/test/scala/com/helio/domain/connectors/ObjectUnionRowsSpec.scala`: the file wording and `isLimitError`
- `backend/src/test/scala/com/helio/domain/connectors/ObjectFileWindowHeapSpec.scala`: new, the measurement, gated by a variable
- `backend/src/test/scala/com/helio/domain/engine/SchemaInferenceTextSkipSpec.scala`: new, the engine against an unskipped reference
- `backend/src/test/scala/com/helio/api/routes/patchsets/PatchSetWideSourceSpec.scala`: a too-wide `gcs`, `s3` and REST source

## Why three assertions in `ObjectPreviewColumnsSpec` changed

They expected a `gcs` or `s3` refusal to carry `FlattenSameHashMessage` (two cases) or `NestedNamesTooLongMessage` (one). Both texts
advise setting a root selector, which these sources do not have, so D4 changes them on purpose: to `HeaderSameHashMessage` and
`FileSourceMessages.NamesTooLongMessage`. The same cases now also check create, `/infer`, preview and a run, one object and a prefix,
and the same-hash rows moved past row 100.

## Evidence

`evidence/red-task1.txt` (red before the fix), `evidence/faults/` (each guard red on a planted fault; fault 11 is D7's),
`measurements.md`, `format-table.md`. REST's unchanged root-selector texts are asserted by `SameHashPreviewRoutesSpec` and
`FlattenedNameBoundPreviewSpec`.

## Batch merges (HEL-2284, HEL-2266, HEL-2300 in one PR)

- `4f67eb444` merges `origin/main` (556bfecd2), no conflict. `git merge` runs no `pre-commit` hook, so that commit was made without
  one; nothing was bypassed, and the two merges below were committed with `git commit`, which runs it over the combined tree.
- `e9dcc42c0` merges HEL-2266 (a858e4248). One conflict, `SourceReadLimits.isLimitError`: HEL-2266's
  `GoogleSheetsMessages.isMessage(e)` (which replaces the single Sheets off message, still in its set) and this ticket's
  `FileSourceMessages.isMessage(e)` are both kept. The file is 398 lines, so **nothing was moved**. The API contract skill file kept
  both edits by automatic merge.
- `e2c781eb6` merges HEL-2300 (a223b4f93), no conflict and no file shared with this ticket.
- After the merges, one comment on `InferredSchema.readNotice` (`domain/model/SourceSchemaModels.scala`) was corrected: a one-object
  read sets it too.
- `156517170` merges `origin/main` (6240aa146, PR #1608), no conflict; the two shared files (the API contract skill, `e2e/README.md`)
  keep both sides. #1608 brought `check:test-rules`, which found three removed tests: the refusal cases rewritten above. The same
  commit adds `removed-tests.json` naming each one's survivor and the planted fault that turns it red. The check then passes, both on
  the staged tree and as CI compares (`--base origin/main --head HEAD`, 102 test files). It reported nothing about HEL-2300's files.

### Checks on 156517170 (logs in `.concertino/runs/HEL-2284/gate-records/`)

| Check | Result |
| --- | --- |
| `test-rules-ci-mode` | OK |
| `ci-checks`: lint, typecheck, format, frontend build and every `check:*` script of the CI workflow | 70 of 70 exit 0 |
| `fe-sheets`, `mcp-sheets` (HEL-2266's frontend and helio-mcp test files) | 48 and 19 tests passed |
| `merged-specs-after-1608` (backend specs naming either ticket's classes or texts, or changed by #1608) | 244 suites, 2,357 passed, 0 failed |
| `browser-sample-flags` (`hel564`, `hel2225`, `hel514-google-sheets-form`; 2 workers, database `helio_hel2284`) | 14 of 14 on the last run |
| `batch-full-0` to `batch-full-5` | 1,566 suites, 16,708 passed, 0 failed, 27 canceled |

The browser sample failed twice before that. The first run (13 of 14) had the servers started without the flags and test hooks
`scripts/e2e-backend.sh` sets; with them exported for this local server, 13 of 14 passed. The one failure then was `hel564` timing
out on its first "Add source" click. It passed 3 of 3 alone and in the next full sample run. Most likely cause: a network change on the
machine while the page loaded (`ERR_NETWORK_CHANGED`), reproduced once with that error; it does not depend on the sign-in (`evaluation-2.md`).

## The whole branch (batch of HEL-2284, HEL-2266 and HEL-2300)

Every file this pull request changes outside this change folder, for the squash check. The other two tickets describe theirs in their own
`changed-files.md`.

- `.claude/skills/helio-api-contract/SKILL.md`: batch
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceRequestModels.scala`: batch
- `backend/src/main/scala/com/helio/domain/connectors/GOOGLE-SHEETS.md`: batch
- `backend/src/main/scala/com/helio/domain/connectors/GcsConnectorDriver.scala`: batch
- `backend/src/main/scala/com/helio/domain/connectors/GoogleSheetsMessages.scala`: batch
- `backend/src/main/scala/com/helio/domain/connectors/GoogleSheetsRequestGuard.scala`: batch
- `backend/src/main/scala/com/helio/domain/connectors/MultiObjectMessages.scala`: batch
- `backend/src/main/scala/com/helio/domain/connectors/ObjectRowUnion.scala`: batch
- `backend/src/main/scala/com/helio/domain/connectors/ObjectStorageDriverCore.scala`: batch
- `backend/src/main/scala/com/helio/domain/connectors/README.md`: batch
- `backend/src/main/scala/com/helio/domain/connectors/RestConnectorResolver.scala`: batch
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestComposer.scala`: batch
- `backend/src/main/scala/com/helio/domain/connectors/RestRowShape.scala`: batch
- `backend/src/main/scala/com/helio/domain/connectors/RestSignIn.scala`: batch
- `backend/src/main/scala/com/helio/domain/connectors/S3ConnectorDriver.scala`: batch
- `backend/src/main/scala/com/helio/domain/engine/EngineSourceLoadOps.scala`: batch
- `backend/src/main/scala/com/helio/domain/engine/FileSourceMessages.scala`: batch
- `backend/src/main/scala/com/helio/domain/engine/SchemaInferenceEngine.scala`: batch
- `backend/src/main/scala/com/helio/domain/engine/SchemaReadLimits.scala`: batch
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala`: batch
- `backend/src/main/scala/com/helio/domain/model/SourceSchemaModels.scala`: batch
- `backend/src/main/scala/com/helio/services/SourceReadRefusal.scala`: batch
- `backend/src/main/scala/com/helio/services/googlesheets/GoogleSheetsConnectorTokenSource.scala`: batch
- `backend/src/main/scala/com/helio/services/googlesheets/GoogleSheetsTokenWiring.scala`: batch
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetSourceStates.scala`: batch
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsGrantFixture.scala`: batch
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsReadMessageSpec.scala`: batch
- `backend/src/test/scala/com/helio/api/routes/patchsets/PatchSetWideSourceSpec.scala`: batch
- `backend/src/test/scala/com/helio/api/routes/sources/HeaderRowLimitRoutesSpec.scala`: batch
- `backend/src/test/scala/com/helio/domain/connectors/GoogleSheetsDriverReadSpec.scala`: batch
- `backend/src/test/scala/com/helio/domain/connectors/GoogleSheetsMessagesSpec.scala`: batch
- `backend/src/test/scala/com/helio/domain/connectors/GoogleSheetsShapeAndGuardSpec.scala`: batch
- `backend/src/test/scala/com/helio/domain/connectors/MultiObjectHarness.scala`: batch
- `backend/src/test/scala/com/helio/domain/connectors/ObjectFileWindowHeapSpec.scala`: batch
- `backend/src/test/scala/com/helio/domain/connectors/ObjectUnionRowsSpec.scala`: batch
- `backend/src/test/scala/com/helio/domain/connectors/RestClientCredentialsDriverSpec.scala`: batch
- `backend/src/test/scala/com/helio/domain/engine/SchemaInferenceTextSkipSpec.scala`: batch
- `backend/src/test/scala/com/helio/services/sources/GoogleSheetsSourceFlowSpec.scala`: batch
- `backend/src/test/scala/com/helio/services/sources/ObjectPreviewColumnsSpec.scala`: batch
- `backend/src/test/scala/com/helio/services/sources/ObjectRowWindowBehaviours.scala`: batch
- `backend/src/test/scala/com/helio/services/sources/ObjectSourceServiceFixture.scala`: batch
- `backend/src/test/scala/com/helio/services/sources/ParquetRowFiles.scala`: batch
- `e2e/README.md`: batch
- `e2e/hel1023-breakpoint-layout-derivation-invalid-states.spec.ts`: batch
- `e2e/hel1023-breakpoint-layout-derivation-valid-layout.spec.ts`: batch
- `e2e/hel1028-layout-undo-redo-visual-revert.spec.ts`: batch
- `e2e/hel1065-pin-toggle-css-fixes.spec.ts`: batch
- `e2e/hel1260-orphan-owner-repair.spec.ts`: batch
- `e2e/hel1275-metric-delta-sparkline.spec.ts`: batch
- `e2e/hel1307-conditional-formatting.spec.ts`: batch
- `e2e/hel1392-remount-request-burst.spec.ts`: batch
- `e2e/hel1521-lane-picker-dependents.spec.ts`: batch
- `e2e/hel1562-landing-page.spec.ts`: batch
- `e2e/hel1572-appearance-preferences-type-style-no-flash.spec.ts`: batch
- `e2e/hel1572-appearance-preferences-type-style-saves.spec.ts`: batch
- `e2e/hel1575-dashboard-tabs-warm-and-palette-warm-cache.spec.ts`: batch
- `e2e/hel1575-delayed-restore-no-update-loop.spec.ts`: batch
- `e2e/hel1575-reload-after-edit.spec.ts`: batch
- `e2e/hel1579-pipeline-spine-layout-layout-and-accent.spec.ts`: batch
- `e2e/hel1579-pipeline-spine-layout-selection-and-sweep.spec.ts`: batch
- `e2e/hel1583-mobile-dashboard.spec.ts`: batch
- `e2e/hel1583-refresh-line-no-shift.spec.ts`: batch
- `e2e/hel1628-source-sample-label.spec.ts`: batch
- `e2e/hel1632-live-output-baseline-burst-and-stale.spec.ts`: batch
- `e2e/hel1632-live-output-server-step-and-screenshots.spec.ts`: batch
- `e2e/hel1646-skeleton-refresh-slot.spec.ts`: batch
- `e2e/hel1648-pipeline-scoped-source-sample.spec.ts`: batch
- `e2e/hel1661-grantee-source-banner.spec.ts`: batch
- `e2e/hel1661-viewer-run-controls.spec.ts`: batch
- `e2e/hel1668-editor-phone-refresh.spec.ts`: batch
- `e2e/hel1668-phone-sheet.spec.ts`: batch
- `e2e/hel1681-refresh-control.spec.ts`: batch
- `e2e/hel1684-draft-structural-phone-and-kept.spec.ts`: batch
- `e2e/hel1692-table-header-touch-scroll.spec.ts`: batch
- `e2e/hel1705-live-output-refresh.spec.ts`: batch
- `e2e/hel1733-draft-outputs-shapes-drafts-kept-drafts.spec.ts`: batch
- `e2e/hel1738-refresh-during-first-load.spec.ts`: batch
- `e2e/hel1750-actions-menu-viewport-fit.spec.ts`: batch
- `e2e/hel1756-popover-viewport-fit-appearance-editor.spec.ts`: batch
- `e2e/hel1756-popover-viewport-fit-provenance-popover.spec.ts`: batch
- `e2e/hel1759-popover-keyboard-focus.spec.ts`: batch
- `e2e/hel1762-popover-clears-bottom-nav.spec.ts`: batch
- `e2e/hel1794-viewer-read-only-scan-self-test-and-editor.spec.ts`: batch
- `e2e/hel1794-viewer-read-only-viewer-flow.spec.ts`: batch
- `e2e/hel1835-no-update-depth-loop-on-load.spec.ts`: batch
- `e2e/hel1837-grantee-schedule-chip.spec.ts`: batch
- `e2e/hel1838-viewer-beta-upsell.spec.ts`: batch
- `e2e/hel2010-source-warning-spacing.spec.ts`: batch
- `e2e/hel2034-button-groups.spec.ts`: batch
- `e2e/hel2034-panel-header-box.spec.ts`: batch
- `e2e/hel2034-steps-lane-clearance.spec.ts`: batch
- `e2e/hel2054-confirm-row-narrow.spec.ts`: batch
- `e2e/hel2083-image-background.spec.ts`: batch
- `e2e/hel2094-shared-pipelines-palette-recents.spec.ts`: batch
- `e2e/hel2181-add-source-brand-tiles.spec.ts`: batch
- `e2e/hel2213-rest-connector-list-failure.spec.ts`: batch
- `e2e/hel2216-feature-flag-sheets-tile.spec.ts`: batch
- `e2e/hel2225-add-source-row-cap-notice.spec.ts`: batch
- `e2e/hel2227-sheets-edit-range.spec.ts`: batch
- `e2e/hel2235-edit-source-row-cap-notice.spec.ts`: batch
- `e2e/hel2257-twitch-source.spec.ts`: batch
- `e2e/hel2271-signed-webhook.spec.ts`: batch
- `e2e/hel2286-dataset-rows-load-error.spec.ts`: batch
- `e2e/hel514-google-sheets-connector-list.spec.ts`: batch
- `e2e/hel514-google-sheets-form.spec.ts`: batch
- `e2e/hel514-google-sheets-return.spec.ts`: batch
- `e2e/hel527-bigquery-source.spec.ts`: batch
- `e2e/hel542-snowflake-source.spec.ts`: batch
- `e2e/hel564-gcs-source.spec.ts`: batch
- `e2e/hel568-s3-source.spec.ts`: batch
- `e2e/hel583-multi-object-source.spec.ts`: batch
- `e2e/hel587-newest-object-source.spec.ts`: batch
- `e2e/hel604-webhook-source.spec.ts`: batch
- `e2e/hel606-incremental-sync.spec.ts`: batch
- `e2e/hel773-top-anchored-mobile-nav-sheet-anchor-and-tap-targets.spec.ts`: batch
- `e2e/hel773-top-anchored-mobile-nav-sheet-scrim-motion-and-reopen.spec.ts`: batch
- `e2e/hel813-mobile-touch-target-floor.spec.ts`: batch
- `e2e/support/auth.ts`: batch
- `e2e/support/cookieSignIn.ts`: batch
- `e2e/support/hel1575-dashboard-tabs.ts`: batch
- `e2e/support/hel1583-glass-nav/basics.ts`: batch
- `e2e/support/hel1608-spine-count-overlap.ts`: batch
- `e2e/support/hel1656-pull-to-refresh.ts`: batch
- `e2e/support/hel2034-add-source-suite.ts`: batch
- `e2e/support/isolateLivePage.ts`: batch
- `e2e/support/state-surface-contrast-guard/cell.ts`: batch
- `frontend/src/features/sources/googleSheets/GoogleSheetsSourceForm.test.tsx`: batch
- `helio-mcp/src/apiTypes/sources.ts`: batch
- `helio-mcp/src/tools/googleSheetsSource.test.ts`: batch
- `openspec/changes/cookie-sign-in-browser-tests/.openspec.yaml`: batch
- `openspec/changes/cookie-sign-in-browser-tests/call-sites.txt`: batch
- `openspec/changes/cookie-sign-in-browser-tests/changed-files.md`: batch
- `openspec/changes/cookie-sign-in-browser-tests/changed-tests.txt`: batch
- `openspec/changes/cookie-sign-in-browser-tests/design.md`: batch
- `openspec/changes/cookie-sign-in-browser-tests/evaluation-1.md`: batch
- `openspec/changes/cookie-sign-in-browser-tests/left-out.md`: batch
- `openspec/changes/cookie-sign-in-browser-tests/proofs-run.txt`: batch
- `openspec/changes/cookie-sign-in-browser-tests/proofs-spec.txt`: batch
- `openspec/changes/cookie-sign-in-browser-tests/proofs.md`: batch
- `openspec/changes/cookie-sign-in-browser-tests/proposal.md`: batch
- `openspec/changes/cookie-sign-in-browser-tests/runs.md`: batch
- `openspec/changes/cookie-sign-in-browser-tests/skeptic-design-1.md`: batch
- `openspec/changes/cookie-sign-in-browser-tests/skeptic-design-2.md`: batch
- `openspec/changes/cookie-sign-in-browser-tests/step1-measurement.md`: batch
- `openspec/changes/cookie-sign-in-browser-tests/tasks.md`: batch
- `openspec/changes/cookie-sign-in-browser-tests/ticket.md`: batch
- `openspec/changes/sheets-run-reconnect-message/.openspec.yaml`: batch
- `openspec/changes/sheets-run-reconnect-message/changed-files.md`: batch
- `openspec/changes/sheets-run-reconnect-message/design.md`: batch
- `openspec/changes/sheets-run-reconnect-message/evaluation-1.md`: batch
- `openspec/changes/sheets-run-reconnect-message/evaluation-2.md`: batch
- `openspec/changes/sheets-run-reconnect-message/mutations.md`: batch
- `openspec/changes/sheets-run-reconnect-message/proposal.md`: batch
- `openspec/changes/sheets-run-reconnect-message/red-run/backend.txt`: batch
- `openspec/changes/sheets-run-reconnect-message/skeptic-design-1.md`: batch
- `openspec/changes/sheets-run-reconnect-message/skeptic-design-2.md`: batch
- `openspec/changes/sheets-run-reconnect-message/specs/google-sheets-source/spec.md`: batch
- `openspec/changes/sheets-run-reconnect-message/tasks.md`: batch
- `openspec/changes/sheets-run-reconnect-message/ticket.md`: batch
- `schemas/sources/create-source-response.schema.json`: batch
