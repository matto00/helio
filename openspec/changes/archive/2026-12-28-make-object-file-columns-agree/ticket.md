# HEL-2284: GCS and S3 single file: columns that start after row 100 are missing from the schema and the preview

## Description

For a GCS or S3 source that reads one JSON file, the schema is made from the first 100 rows. A run reads the whole file, so it can have columns that the schema and the preview lack. Whether a nested object becomes one column or several can also differ, because that depends on all the rows read. This is older than HEL-2268, which made the preview match the schema.

Reported by the HEL-2268 lane from the code; reproduce it first with a file of more than 100 rows.

Priority: Medium. Labels: Follow-up, Bug. Fix it before `gcsSource` or `s3Source` is turned on for users.
origin_kind: followup. origin_ticket: HEL-2268.

## Acceptance criteria

- For a file of more than 100 rows, the schema has every column that a run produces, or the app says clearly that later columns were not looked at.
- The other modes (prefix, pattern, newest file) are checked for the same thing.
- The cost of reading more rows is measured and bounded.
- The refusal text for a single file no longer advises setting "the root selector", which a file source does not have.

## Scope notes (from the driver)

- Reproduce first, red: more than 100 rows with a new column after row 100, and a nested object that changes shape after row 100. If it does not reproduce, stop.
- Compare the schema at creation, the schema on refresh, the preview and a run on the same file; write down how many rows each reads before and after.
- A column's type can also change after row 100 (number, then text): treat it like the missing column.
- Check JSON arrays, NDJSON, CSV and Parquet, and the prefix, pattern and newest modes. Report each as same fault, no fault or not applicable, with its test.
- Existing column and size limits stay as they are and hold, with a message, on every path. None is removed or raised.
- Measure time and memory for a small file and one at the size limit, on production's shape (1 CPU, 3 GB container: a 1,536 MB heap). State the bound and what the user sees at it.
- No more remote requests than today. No billed-source rule changes. No flag change. No migration.
- Find every refusal text with "the root selector" that a file source can reach. REST texts stay.
- Say what a user with an existing saved source sees.
- No live bucket exists here: use the in-process fakes, and say plainly that live buckets were not tested.
- Test rules: cheapest test that sees the fault; extend existing specs; no new browser test unless the app shows a new kind of notice.
