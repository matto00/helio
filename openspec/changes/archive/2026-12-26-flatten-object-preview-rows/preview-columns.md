# Preview, schema and run columns by source kind (task 3.1)

"Match" is for one nested JSON input, after this change.

| Kind and mode | Preview | Schema | Run | Match | Evidence |
| --- | --- | --- | --- | --- | --- |
| GCS, single file | dotted | dotted | dotted | yes, up to 100 rows (note 1) | `GcsObjectPreviewColumnsSpec` (red before the fix: `address`, `id`) |
| S3, single file | dotted | dotted | dotted | yes, up to 100 rows (note 1) | `S3ObjectPreviewColumnsSpec` (red before the fix) |
| GCS and S3, prefix | dotted | dotted | dotted | yes | both `ObjectPreviewColumnsSpec` classes (green before; fails under mutation 4) |
| GCS and S3, pattern | dotted | dotted | dotted | yes | the same |
| GCS and S3, newest file | dotted | dotted | dotted | yes | the same |
| REST | dotted | dotted | dotted | yes, unless a column starts after row 10 (note 2) | preview = schema: `SourceServiceInferAndRefreshSpec` "returns flat dotted keys"; schema = run rows = flattened preview at function level: `MapAwareJsonFlatteningSpec` 4.5 |
| Webhook | dotted | dotted | dotted | yes, unless a column starts after row 10 (note 2) | preview: `WebhookIngestBoundsSpec` "preview at most ten rows, flattened"; schema: `WebhookIngestAuthSpec` (`o.sku`); run: `WebhookPipelineRunSpec` "read exactly the latest delivery, flattened" |
| SQL | scalar columns | the same | the same | yes (no nested objects) | read from code, no spec for nesting: `SqlRowReader` reads every non-numeric, non-boolean value with `getString` |
| BigQuery | record = JSON text | `string` | JSON text | yes (never split) | read from code: `BigQueryTypes` turns a record or repeated column into JSON text for every path; `BigQuerySourceServiceSpec` previews a flat result only |

## Note 1: a single file of more than 100 rows

The schema is inferred from the first 100 rows and the preview follows the schema. A run reads up to the row cap (default 1,000), so a column first seen
after row 100, or a map/struct decision that changes over the larger window, can make a run differ from both. This existed before this change and is
between schema and run.

## Note 2: REST and webhook, a column that starts after row 10

Not the cause of this ticket (both previews flatten). Neither adds a null for a column that none of the 10 shown rows holds, so the preview lacks a
column the schema has. Confirmed with a temporary probe, not committed: 10 rows of `{"a":{"b":i}}` and an 11th holding `a.late` gave

- REST: schema `a.b, a.late`; preview `a.b`.
- Webhook: schema `a.b, a.late`; preview `a.b`. The run read 11 rows (`rowCount` 11) but its reply carries a 10-row sample, so the probe says nothing
  about the run's columns.

Reported as a follow-up; not changed here.
