# HEL-1588 AC3 sweep (for the PR body)

Root cause: a `panels` config column present on `PanelRow` but absent from `PanelRepository.configColumnsOf` /
`configColumnValuesOf` is silently not written by the single PATCH (`PanelPatchOps`) or the batch config patch
(`PanelMutationRepository`). `TypedConfigColumnsGuardSpec` now derives all 20 `panels` columns from the Slick table
and fails if one is neither in the tuple nor in the named non-config allow-list.

## Content-panel fields

| Panel | Field (column) | Result |
| --- | --- | --- |
| image | `caption` (`image_caption`) | FIXED (was missing from the tuple) |
| image | `imageUrl` (`image_url`), `imageFit` (`image_fit`) | checked: in the tuple |
| markdown, text | `content` (`content`) | checked: in the tuple |
| divider | `orientation`, `weight`, `color` (`divider_*`) | checked: in the tuple |
| form | `form_config` | checked: in the tuple |
| group | `group_config` | checked: in the tuple |
| output | `output_id`, `output_controls` | checked: in the tuple |
| chart annotation | `chart_annotation` (V59) | checked: not a `panels` column on `PanelTable` today (moved to output config) |

Only `image_caption` was missing. The guard spec proves the others mechanically (red on main naming only
`image_caption`; mutation removing `group_config` also goes red).

## Other write paths checked

duplicate (copies the whole row), create / batch create / snapshot restore (insert every column), group membership
(`group_config` only), patch-set apply and undo (go through the PATCH path; undo already sends `caption: null` for
images), proposal apply (creates through the insert path).

## helio-mcp seam (D4)

`update_panel` (`helio-mcp/src/tools/writeEdits.ts`) takes `config: z.record(z.string(), z.unknown())`;
`buildUpdatePanelBody` (`tools/updateSchemas.ts`) copies it as-is and `HelioApi.updatePanel` sends it verbatim. `null`
and blank captions reach the backend unchanged, so no helio-mcp change is needed; the REST route spec is the wire seam.

## Mutation

Removing `group_config` from both tuples (types and values): `TypedConfigColumnsGuardSpec` fails with
`panels columns missing from configColumnsOf/configColumnValuesOf ... HashSet("group_config") was not empty`.
Restored with `git checkout`.

Cycle 2 (evaluation-1.md CR1): with `imageCaption` dropped from both tuples, `ImagePanelCaptionPatchSpec` goes red
(7 of 8 cases; the leave-unchanged case stays green). The new PATCH-response assertions fail first: line 65 (repro,
response caption `Some("Old caption")` instead of `Some("New caption")`), line 72 (set on a captionless panel: `None`
instead of `Some("First")`), line 85 (null clear: `Some("Gone")` instead of `None`). Restored with `git checkout`.
