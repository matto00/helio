## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit f0785498ce70727bafd81635b83239eee668881d against live base 98de750f1202b4d893c0a314d1971a1b2be92927 (also `origin/main`).

### What I verified (with evidence)

**Acceptance criteria**

| Criterion | Evidence |
| --- | --- |
| Same columns as the schema, empty cell where the shown rows have no value (REST) | `SourceRefreshPreviewOps.previewRest` passes `rowsForConfig` to `ObjectPreviewRows`. `rowsForConfig` and schema detection (`RestSchemaInference.fromPage`) both read `RestRootSelector.read(json, config)`, and both take names from `JsonFlattener.leaves` over the same map paths, so the sets cannot differ. |
| The same (webhook) | `withStoredColumns` adds the stored schema's names. An incremental preview flattens by the stored shape (`EnginePreReadOps.parsePre`), so a small window cannot name a column differently from the stored list. |
| Preview, schema and run compared for one nested example of each kind | `RestPreviewColumnsSpec`, `WebhookPreviewColumnsSpec`, plus a Google Sheets case. The run side takes the names over all rows the engine loads. |
| Same order | Reply: `ordered` sorts by code unit, as `fieldsAndUntyped` does. Page: `orderColumns` over `inferredSchema`. |
| No extra request, migration, text, setting or flag | The REST spec counts exactly one request per preview. None of the rest is in the diff. |

**In the running app, at this head** (own servers, lane database, webhook flag through the documented override)

- Webhook, `replace`, 12 rows with `address.zip` from row 11: reply and page give Zip, a10, a2, address.city, address.zip, age, id, equal to the schema
  table; `address.zip` is a dash in all 10 rows. `/home/matt/Development/helio/.concertino/runs/HEL-2285/evidence/.concertino/scratch/HEL-2285/skeptic/hook.png`
- REST against a public JSON address (nested, 10 rows, 15 columns), which the evaluator had not tried: the keys of the first row equal the schema's names in
  the same order (15 of 15), and the page headers follow. This reply has no late column; that case rests on the service spec.
  `/home/matt/Development/helio/.concertino/runs/HEL-2285/evidence/.concertino/scratch/HEL-2285/skeptic/rest.png`
- No console warning or error on the REST page. The layout is the existing grid; only names and order change, so nothing diverges from the design standard. I saw light only;
  dark is the evaluator's `replace-dark-1280.png`, which I looked at.

**Tests can fail.** I read the raw mutation logs: 17, 7, 3 and 1 failures, as `mutations.md` says. The red run is on the base commit.

**Gates.** Records at this head: lint, typecheck, format, build exit 0; jest exit 0 (frontend 14386 passed). My small rerun `skeptic-jest`: 7 suites, 64 passed.

**The full backend run: exit 1, 2 of 16908 failed. Neither can be caused by this change.**

- `SqlHostSeamSpec` (c): `BindException: Address already in use` while the test opens its own listener, before product code. The SQL driver is not in the diff.
- `WideRowRunSameHashSpec` R2: a processor-time ratio of 0.52 against an allowed 0.50. It times `OutputRowReads` over a CSV pivot. The production change is preview
  code; `JsonFlattener` differs by one comment line. Its neighbour swung from 100 to 840 ms for the same work in that run.
- Both passed alone on the same code (13 of 13), and the full run on 4d5bca6b4, which already held this change, was green (exit 0).
- So there is no green full backend run on this exact head. The one in CI has to be green before a merge.

**Merge of main.** `useSourcePreview.ts` differs from main only by two imports, the `rowHeaders` memo and the returned `headers`; HEL-2293's reports and `drop` are untouched.

Clean up: my user, its two sources and its connector are deleted from `helio_hel2285` (counts 0), and the servers are stopped.

### Verdict: CONFIRM

### Non-blocking notes

- The PR text should say that the page order also changes for GCS, S3, Twitch and Snowflake previews (design D4).
- For a paged REST source the schema is page one's, as before, so a run that reads more pages can hold columns neither schema nor preview has. Not this ticket.
- A REST reply with a `null` element among the first 10 breaks the page's column derivation (`Object.keys(null)`), read from the code only. `deriveColumns` on main does the same, so it is
  not a regression. The new memo makes the hook a second place to fix; it fits the filed "Empty item in a REST reply" follow-up.
- Both failing tests belong with the unstable-test work.
