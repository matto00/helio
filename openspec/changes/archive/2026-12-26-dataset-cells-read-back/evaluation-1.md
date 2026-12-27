## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit `86e6619d28b926657a82701474708319b246276f` against base `92dcc42bf55baaf23b767e3e7d27f3cdebdd0295`
(origin/main has not moved past it).

### Phase 1: Spec Review — PASS

Issues: none.

- Both ticket criteria are met: the refusal uses HEL-604's rule (`StorableJson`, called by the webhook reader too), and the
  other stores are written down in `stores.md`.
- Every writer of `dataset_rows` / `dataset_schema` was re-derived from the code (`insertDatasetSourceAction`,
  `rowsTable ++=` at four sites, `patchRow`). Each passes the check; the list in `stores.md` is complete.
- `stores.md` against `red-run/stores-probe-before.txt` and `-after.txt`: every row marked "probe" has a matching line with
  the stated result. The rows not probed (Parquet, Output history, alerts, `outputs.schema`, `last_source_schema`) say so.
- C1: no second character list in `backend/src/main`. C2: the red commit (28 of 31 failing) precedes the fix, and 11
  mutation runs are saved. C3: see the live probe below.
- The five design decisions with a visible limit (raw character in fetched data, stored `1e500`, step configs) are kept as
  non-goals and reported.

### Phase 2: Code Review — PASS

Issues: none.

Gates I ran in the worktree:

- `testOnly` over 135 suites (storable-value specs, datasets, data sources, form submit, webhook, patch-set undo, assistant and
  authoring conversations, node snapshots and payloads, upsert, malformed bodies): 1244 passed, 0 failed, 3 cancelled.
- `check:scala-quality`, `check:schemas`, `check:spec-structure`, `check:openspec`, `check:repo-integrity`,
  `check:test-temp-dir-hygiene`, `format:check`: all pass.
- I did not repeat the whole backend suite. The executor's ten saved shard outputs each end in "All tests passed" (1481 suites).
- No `frontend/**` file changed, so the frontend gates do not apply.

Points checked in the code:

- `WebhookPayloadReader`: a pure move; the walk with an always-true number test gives the same answer as before.
- The persistence parsers: every change is a one-for-one swap to `StoredJson.parse`; the two merged expressions
  (`DataSourceAppendOps` cells, `parseDeclaration`) are equivalent. The only behaviour change is the wider reader.
- `DatasetBody` replaces the stock spray unmarshaller only at dataset and form-submit routes; no wrapper check is lost
  (the same-hash name limits run in the services).
- `numberFits` works from precision and scale, so no huge number is written out.
- No file passes 400 lines; no inline qualified names were added.

### Phase 3: UI Review — PASS

Servers on 7702/10609, database `helio_hel2270`.

**Live API probe** (187 requests, 0 unexpected results). Twelve bad values (U+FFFF raw and escaped, U+0000, both kinds of lone
surrogate, `1e500`, `1e309`, `-1e400`, `1e-500`, `1e2000000000`, `-1e-2000000000`, `0e2000000000`) through create, append,
replace, row edit, refresh, form submit as JSON and as multipart, patch-set create and an inline pipeline root; also names,
defaults and nested object cells.

- Every dataset and form route answered `400` in under 2 s, naming row and field, and a checksum over the user's stored rows and
  schemas did not change.
- No response held the value, and the backend log holds neither the marker text nor a U+FFFF after the whole run (this includes
  the broken multipart `values` part).
- The raw character stays `400 The request body is not valid JSON.` for a text source, a REST source, a rename, a patch set, a
  panel create, and 1,001 occurrences.
- A CSV with a raw U+FFFF: a run into an existing dataset and into a new one fails with the row and field and creates nothing; a
  plain run succeeds and the Output's rows return the character.

**UI** at 1440, 1100, 768 and 390 px: the row grid and the form both show the refusal text as an alert, the form field is marked
invalid, nothing overflows, and the only console errors are the browser's own lines for the `400`. After a refusal the corrected
form submits, and a stored U+FFFF cell opens in the grid and can be fixed.

### Overall: PASS

### Non-blocking Suggestions

- `FormSubmitStorableValueSpec`, "a multipart values part that is not a JSON object": the spec scenario also says no log line holds
  the submitted text, but the test checks only the response. I confirmed it live; a log assertion would keep it true.
- `DatasetStorableValueRoutesSpec`, "answer an exponent the parser cannot hold": the message is printed with `info`, not asserted,
  though `stores.md` cites this test for it.
- A dataset create with a raw U+FFFF in the source's own `name` is now accepted (it was a `400`), as the escaped form always was.
  The name is a `text` column, and listing, running and deleting such a source all work. Worth one line in `stores.md`.
