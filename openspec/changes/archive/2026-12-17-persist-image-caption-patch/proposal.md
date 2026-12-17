## Why

`PATCH /api/panels/:id` on an image panel answers 200, but the stored caption (and the response, which reads the row
back) keeps the old caption. The domain patch computes the new caption correctly; the write never stores it, because
`image_caption` is missing from the shared typed-config column set (`PanelRepository.configColumnsOf` /
`configColumnValuesOf`) that both the single-panel PATCH and the batch config-patch path write. This is the fifth
column to hit this trap (`output_id` HEL-909, `form_config`, `output_controls`, `group_config` before it).

## What Changes

- Add `image_caption` to the shared typed-config column set, so PATCH and `POST /api/panels/updateBatch`
  (`fields: ["config"]`) both store a caption set, clear (null or blank) and leave-unchanged (absent).
- Add a guard test that fails when any typed-config column on `PanelTable` is missing from the shared set, so the
  next new column cannot repeat this.
- Tests read the stored value back (fresh GET or DB row), never only the PATCH response body.
- Check every other content-panel config field (markdown, divider, image url/fit, form, group, output placement)
  against the same root cause and list each as fixed or checked in the PR.

## Capabilities

### New Capabilities

### Modified Capabilities
- `image-panel-type`: the caption round-trip requirement now requires the stored value (a fresh read), not only the
  PATCH response, to reflect set / clear / leave-unchanged.
- `panel-batch-update`: the typed-config column parity requirement gains a guard that every typed-config column on
  the panels table is in the shared set.

## Impact

- Backend: `PanelRepository.scala` (column set), new/extended backend specs. Batch-update route behaviour changes
  only by now storing the caption; no route code changes.
- No migration, no frontend change, no API shape change. helio-mcp documentation already describes the fixed
  behaviour.

## Non-goals

- Refactoring the PATCH/batch write paths or the appearance merge (HEL-1566).
- Image caption binding to data fields.
