# Mutations (task 4.1)

Each was applied on its own and then undone. The logs are the runner's own output.

| Mutation | Failing tests | Log |
| --- | --- | --- |
| 2.1 reverted (`SqlRowReader` back to `JsNumber(BigDecimal(v))`; same as the unchanged code, run with the same spec) | the 10 cases of `SqlNonFiniteNumberSpec`, each with "SQL execution failed" | `evidence/red-backend.txt` |
| 3.1 reverted (`fetchRestPreview` answers the reply as sent) | `dataSourceService.fetchRestPreview` "gives a null item as a row with no values and keeps the reply's other fields"; `SourceDetailPanel.nullItem` "shows the other rows, the null item as a row of empty cells" and "stays usable when every item is null" | `evidence/red-frontend.txt` |
| `flattenedRows` drops null items | `RestPreviewColumnsSpec`, the 3 "count a null item ... as a row" guards | `evidence/mut-drop-null.txt` |
| `flattenedRows` turns a null item into an empty row | the same 3 guards | `evidence/mut-empty-row.txt` |

The 3 guards are green on the unchanged code (`evidence/red-backend.txt`): they pin behaviour this change keeps.
