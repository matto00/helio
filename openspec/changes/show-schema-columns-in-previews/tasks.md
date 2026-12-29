### Backend

- [x] 1.1 Red first: write the tests of 3.1 and 3.2, run them on unchanged main code, commit the verbatim runner output as `red-run.txt`
- [x] 1.2 `ObjectPreviewRows`: keep non-object rows in place, complete the first object row, order keys by name with `LinkedNameMap`; second entry for flat rows plus column names; `private[helio]`
- [x] 1.3 File drivers pass only the objects of their window, so their previews keep the same rows and values
- [x] 1.4 `SourceRefreshPreviewOps`: REST preview through `ObjectPreviewRows`; delete `previewHead`; pass the user to `previewWebhook`
- [x] 1.5 `SourceWebhookOps.previewWebhook`: read the stored column names after the rows through `StoredSchemaLists`, both modes
- [x] 1.6 Update the connectors README ("Preview columns"), scaladoc that names the old behaviour, and the preview lines of `helio-api-contract/SKILL.md`

### Frontend

- [x] 2.1 `orderColumns`: drop the quadratic `indexOf`, same result
- [x] 2.2 `useSourcePreview`: `headers` for row previews in the schema's order, memoised

### Tests

- [x] 3.1 REST spec: a nested reply whose column starts after row 10: preview columns = schema columns = run columns, in order, null where empty; one upstream request per preview; a map column; a non-object row among the shown ones; a `header_row` reply
- [x] 3.2 Webhook spec: the same nested comparison in `replace`; `incremental` with a column only in older deliveries, and one whose rows were dropped; order; zero rows
- [x] 3.3 GCS/S3: `ObjectPreviewColumnsSpec` still green, order asserted in one existing case
- [x] 3.4 Jest: the page's preview header order equals the schema's (mixed case and numbered names), an extra live column last; `orderColumns` duplicates
- [x] 3.5 Mutations: remove the null fill, the ordering, the stored-schema read, and check a test fails for each; record in `mutations.md`
- [x] 3.6 Gates: changed specs, scalac warnings, lint, typecheck, format, jest, then one full backend suite through `gate-run.sh`

## Standing Constraints

- [C1] Never read, search or print a secrets file (.env, .env.<name>, scripts/concertino/.concertino.env, .claude/settings.local.json); never dump an environment; never copy the scripts folder
- [C2] No push, PR, CI run, merge, ticket filing, prod, release or concertino sync from a sub-agent
- [C3] No extra request to the user's API, no migration, no new text, setting or flag
- [C4] At most 2 test workers, nice -n 19, one sbt (`nice -n 19 sbt -J-Xmx6g`), HELIO_TEST_JVM_XMX=2g; heavy runs once per code version through gate-run.sh; lane database helio_hel2285
- [C5] Red first with verbatim runner output; cheapest test that sees the fault; no new browser test
- [C6] Stop only processes you started, by exact PID; Write/Edit for file edits; scratch in the main checkout's .concertino/scratch/HEL-2285
- [C7] A refused call parks the step; never retry it in another shape
