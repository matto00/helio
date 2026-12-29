# Mutations (task 3.5)

Each was applied to the committed code (4d5bca6b4), run, and reverted with `git checkout`. Backend runs:
`sbt "testOnly *PreviewColumnsSpec"` (73 tests). None survived.

| Mutation | Where | Result |
| --- | --- | --- |
| No null fill (`missing` empty) | `ObjectPreviewRows.completed` | 17 failed: REST 2, webhook 3, GCS 6, S3 6 |
| No ordering (`JsObject(fields.toMap)`) | `ObjectPreviewRows.ordered` | 7 failed: REST 3, webhook 2, GCS 1, S3 1 |
| No stored-schema read (`names` empty) | `SourceWebhookOps.withStoredColumns` | 3 failed: webhook 3 |
| No page ordering (no `headers` for row previews) | `useSourcePreview` | 1 failed: "the preview's column order" (`SourceDetailPanel.objectPreview`) |

## Guards added on the merge of origin/main (HEL-2293)

Applied to the merged tree and reverted.

| Mutation | Where | Result |
| --- | --- | --- |
| No page ordering, Sheets source with the notice shown | `useSourcePreview` | 1 of 22 failed: "offers Connect without a grant and saves the way back" |
| A failed read passes no message to the notice | `useSourcePreview` `reportSourceReadFailed` | 4 of 22 failed, the existing Reconnect tests among them |
| No ordering (`JsObject(fields.toMap)`) | `ObjectPreviewRows.ordered` | 1 of 13 failed: the five-column case of `GoogleSheetsSourceFlowSpec` |

A first form of the Sheets assertion used the spec's three-column sheet and survived the last mutation (a map of up to four keys keeps
its filling order), so it was replaced by the five-column case.
