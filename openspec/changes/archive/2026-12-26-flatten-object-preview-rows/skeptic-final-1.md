## Skeptic Report — final gate (round 0, skeptic-final-1.md)

Reviewed `dc22b33b6a85361b7101401eaebd97eeb3c70dd8` against live base `92dcc42bf`. Backend only; no UI step.

### What I verified (with evidence)

- **AC1, preview = schema = run for one file.** By code: `ObjectPreviewRows` classifies the same 100-row window `inferSchema` reads and takes
  the leaves of every row in it. By fuzz (temporary probe, deleted): 20,000 random windows of 0 to 24 rows, up to 13 levels deep, with keys
  such as `""`, `"."`, `"a."`, `".a"`, a literal `a.b` beside nested `a.b`, empty objects, nulls, arrays, and object/scalar mixes at one path.
  Preview keys = `inferSchemaFromRows` names = `PipelineRowJson.jsRowToRow` keys in every window; no object value was left; row count was
  `min(10, n)`. Controls: the raw rows disagreed with the schema in 18,333 windows, classifying only the first 10 rows in 10,512; 113 had a map.
- **CSV, Parquet and edge documents.** Through the S3 driver: CSV with headers `a.b,a,x y`, a header-only CSV, `[]`, `{}`, `[{}]`, scalars among
  objects, `[{"a":1},{"a":{"b":2}}]` and the `a.b` collision: preview keys = inferred names, and CSV cell values were unchanged. Three Parquet
  fixtures went through the parser and `ObjectPreviewRows`; nested structs become `addr.city`, `nested.a.b`, as in the schema.
- **AC2 and AC3.** `threeWays` compares the real service's preview, the stored schema column and an engine run, for single, prefix, pattern and
  newest-file sources. Ran fresh: 14 tests per vendor, all green, within a run of 33 suites (314 passed, 1 canceled: an opt-in heap measurement).
  The one failure there was my probe lacking the Parquet child's test classpath; with it set the probe passed 3 of 3.
- **Red first.** `red-run.txt` (12 passed, 16 failed) was committed in `0ae83cee3`, before the fix.
- **Limits.** Reads, permits and row charges still precede flattening. The nested-name refusal is the `Left` inference gives, and
  `previewGcs`/`previewS3` turn it into a `422` naming the source.
- **Cost of the wider read.** No extra request and no larger parse. The rows-pool claim is for 100 rows instead of 11, as for inference.
  500,000 distinct columns over 100 rows: 415 to 461 ms against 910 to 1,058 ms for inference of the same rows.
- **Spec delta** matches the code, including the null for a column no shown row holds.

### Verdict: CONFIRM

### Non-blocking notes

- Past 100 rows a run can have columns the schema and preview lack. This predates the change and is disclosed in the README and design.
- A very wide sparse file gets a larger reply: the 500,000-column case answered 8.8 M characters against 0.7 M for its raw first 10 rows, because
  every missing column is a null in row 1. The parse limits bound it, and the prefix modes and the schema reply grow the same way.
- I did not rerun `testFull`; CI must supply it for this commit.
