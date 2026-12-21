## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `31ab8ce14c46738d61fc7d90efb9d554c3286d9e` against origin/main `c4752535723f43631d372a0e052f1965a4f422f5`.

### Phase 1: Spec Review — PASS

Issues: none.

- **Every path is covered.** `BigQueryTypes.row` and `inferredSchema` are each called once, both after `BigQueryConnectorDriver.read`, where the
  check sits. By reading the callers: create and refresh go through inference; `/infer` through `inferSchemaWithKey`; preview, pipeline run,
  sample and draft preview through `fetchInUnit`. The connection test does not call `read`, and builds no rows or schema.
- **Status.** Each caller sends the refusal through the read-limit mapping, so 422, or `fetchError` on create. Preview, refresh and create are
  tested at service level; `/infer` and run I checked by reading.
- **D8, no column or cell bound: I agree.** BigQuery sends every cell, so shaping adds one map entry per cell already parsed and held. The cost
  is linear in the reply, unlike a header row over empty rows. Measured: 10,000 columns x 75 rows took 95 ms. A 1,000-column limit would
  refuse real tables. D8 is also open about what it leaves unsolved (cells held across pages).
- **Message.** The new wording is the same in code and tests, and docs and specs agree with it. The old wording survives only in `evaluation-1.md`, which is history.

### Phase 2: Code Review — PASS

Issues: none blocking.

- **`tooManySameHash` is correct.** It stops at the ninth different name, and repeats of one name are accepted (tested with 20,000).
  10,000 same-hash names took 17 ms, 10,000 ordinary names 1 ms.
- **Nesting depth is safe.** The JSON parser refuses a schema nested 5,000 deep. At 490 levels, close to what it allows, both `parseSchema` and
  the check finish without overflow.
- **`JsonFlattener`** differs from origin/main by one word.
- **Red runs are genuine.** I re-ran both red commits in a throwaway worktree. `8e914850b`: the same 2 of 4 fail. `752418a5f`: the same 1 of 4 fails,
  also "pulled 20000 of 20000". The committed files are byte-identical to the runner output.
- **Mutations.** The saved runs of M1, M2 and M3 match `mutations.md` (2, 1 and 1 failures). I read them and did not repeat them.
- **Tests.** domain/connectors, domain/engine, api/routes/sources, services/sources: 4,279 passed, 0 failed. `SqlRowReaderSpec`, which failed once in
  cycle 2, passed. Hook checks (schemas, format, openspec, spec-structure, scala-quality, no-credential-leak, test-temp-dir-hygiene) exit 0.

**Sweep table.** Nothing marked safe is unsafe. One wording point: `tooManySameHash` is not strictly linear. Its outer map is a
`mutable.HashMap`, and names with different hash codes can still be picked to share a bucket: 10,000 of them took 150 ms, once per read. That is
harmless at 10,000 columns. The rows themselves are not affected (68 ms for 75 rows), because `VectorMap` uses the whole hash.

**Rows marked "not safe, not changed".** This diff did not make them worse. My view for triage:

| Item | Measurement | Severity |
| --- | --- | --- |
| Plain REST keys that share a hash code | The executor's numbers: about 1.6 s of CPU for 8,000 keys, quadratic. I did not repeat them | Medium, the first to fix. Any signed-in user can point a source at a server they control, and one reply may hold far more than 8,000 keys. I did not test how far the other read guards cut that |
| `ConvertFormatStep` `header.distinct` | One cell at the 1,048,576-character limit (31,775 same-hash names): 2.0 s for the step, against 6 ms for 95,000 ordinary names. 16,000 names: 0.5 s | Medium. It is capped per cell but repeats for every row; I did not check whether a run deadline stops it |
| `ConvertFormatStep` `keys.toSet` | Not measured | Same class as the line above; fix them together |

### Phase 3: UI Review — N/A

No frontend change.

### Overall: PASS

### Non-blocking Suggestions

- `.claude/skills/helio-api-contract/SKILL.md:45` lists what a BigQuery read refuses but not this refusal. Add "more than 8 column names, or sub-field
  names of one record, sharing a hash code: `422`".
- The `tooManySameHash` scaladoc and the sweep table say "linear"; "linear for ordinary names, about 0.15 s at worst for 10,000" is accurate.
- `red-run-4.txt` is missing from the list in `files-modified.md`, as are `SourceReadLimitsSameHashSpec` and `BigQuerySourceServiceSpec`.
