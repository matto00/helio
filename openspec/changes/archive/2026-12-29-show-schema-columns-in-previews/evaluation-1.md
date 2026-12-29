## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: d9592c36cc7f277931535100d20f59daade0c60a, against live base 960eaee0063e26b36db848b0b3b7bb0917d80b76.

### Phase 1: Spec Review — PASS
Issues: none.

- "Same columns as the schema, empty cell where the shown rows have no value": REST goes through `ObjectPreviewRows` over the reply it already
  reads; webhook takes the stored schema's names in both modes. Both confirmed (webhook in the running app, REST by its service spec).
- "A test compares preview, schema and run columns for one nested example of each kind": `RestPreviewColumnsSpec`, `WebhookPreviewColumnsSpec`.
- Driver scope: same order; no extra request (the REST spec counts 1 per preview); no migration, text, setting, flag or production setting in the diff.
- Differences from a run (a column whose rows were dropped) and the exception for a REST reply whose shown elements are all non-objects are stated in
  the spec or design. The page order also reaching GCS, S3, Twitch and Snowflake is disclosed (D4).
- Constraints C1 to C7: nothing in the diff breaks them.

### Phase 2: Code Review — PASS
Issues: none.

Gates (one run per code version). `gate-run.sh check` at the reviewed HEAD answered REUSE for all six, and I read the logs:

| Gate | Result |
| --- | --- |
| lint, typecheck, format:check, frontend build | exit 0 |
| jest (root and frontend) | frontend 1432 suites, 14353 passed |
| backend testFull | 16881 passed, 0 failed, 27 canceled, 0 aborted; both new specs' tests are in the log |

Run by me: jest over the source panel, `columnOrder` and `inspectColumnOrder` (10 suites, 88 passed, record `eval-jest-spot`); and the
scala-quality, openspec, spec-structure and test-rules checks (clean).

- **The red is real.** `red-run.txt` is byte for byte the runner logs `red-backend` + `red-jest2`, recorded on base commit 960eaee00. The failures are the
  fault itself: the webhook set lacks `address.zip`, `a.old` is not found, the header order is the natural sort. They are not compile or fixture errors.
- **The tests can fail.** The raw mutation logs match `mutations.md` for the three backend mutations: 17, 7 and 3 failures. The two cases green on
  main (all-scalar reply, source with no rows) are guards, not proofs.
- **Cost.** Service and route specs with an in-memory reply, one line in an existing GCS/S3 case, one jest case in an existing file, no browser test.
  This is the cheapest level that sees preview, stored schema and engine together.
- **Order rule.** Scala's string `sortBy` and the client's `<` both compare UTF-16 units, so reply and page agree, also when the page's saved schema is stale.
- **File drivers** pass only objects, so their result does not change. The new `orderColumns` gives the same result as the old filter.
- **Access.** The stored names are read in the caller's own scope after the ownership check. No file is over 400 lines except the README (416, a document).

### Phase 3: UI Review — PASS
Issues: none.

Own servers on 7717/10624, lane database only, `HELIO_FEATURE_FLAGS=webhookSource=free,beta,owner` for that process (the documented override).

| Source | Theme, widths | Preview header |
| --- | --- | --- |
| `replace`, 12 rows, `address.zip` from row 11 | dark, 1280 and 390 | Zip, a10, a2, address.city, address.zip, age, id: equal to the schema table; `address.zip` is a dash in all 10 rows |
| `incremental`, older delivery with `B` and `old.note`, then the 12 rows | light, 1280 and 390 | B, Zip, a10, a2, address.city, address.zip, age, id, old.note: equal to the schema table; rows 3 to 12; `B` and `old.note` are dashes |

- No page overflow at either width; at 390 the grid scrolls inside its own box. No console error or warning in these flows.
- A source with no rows shows "Source returned no rows."; with the backend stopped the page shows "Failed to fetch preview." and Retry.
- Not checked in the app: a REST source (it needs an outside host), a full theme by source by width grid, and the 1440, 1100 and 768 widths (the lane brief asked
  for 1280 and 390). The REST reply is covered by its service spec, and it takes the same page path.
- Clean up: the user and its three sources are deleted from `helio_hel2285`; servers stopped.

Screenshots: `/home/matt/Development/helio/.concertino/runs/HEL-2285/evidence/eval-1/`.

### Overall: PASS

### Non-blocking Suggestions
- `RestPreviewColumnsSpec.scala:28`: `private final case class Source` inside the class gives the compiler warning "The outer reference in this type test
  cannot be checked at run time". Dropping `final` removes it. Many other specs already have the same warning.
- `proposal.md`, `design.md` and the PR text should keep naming the page order change for GCS, S3, Twitch and Snowflake, since users of those sources will see it.
