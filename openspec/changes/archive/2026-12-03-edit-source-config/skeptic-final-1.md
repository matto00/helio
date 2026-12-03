## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `ef57165d3d3add18a1704b5d17e0a526f0b1546b`. The base was resolved live with resolve-review-base.sh:
`a6aaa3a5434628d069f3dea78f8ea367d15b85fa`. There are 3 commits and 64 files. Spawn-cwd guard: `READY`. Scratch is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1907/skeptic-final-1/`.

### What I verified (with evidence)

**Gates, re-run fresh by me**
- `sbt -J-Xmx3g testOnly` on SourceConfigEditRoutesSpec, SourceConfigEditSpec, SourceConfigEditReinferSpec and
  PatchSetDataSourceNameOnlySpec, against the lane DB: `Tests: succeeded 37, failed 0`.
- Frontend jest (3 workers) on editSettings, sourceConfigEditService, EditSourceSettings, parseRestPagination and SourceDetailPanel:
  5 suites, 77 tests passed.
- helio-mcp `updateDataSource.test.ts`: 40 passed.
- Frontend `typecheck` and `lint` (`--max-warnings=0`): both exit 0.
- For the other gates (full sbt shards, full jest, e2e) I rely on evaluation-1 and evaluation-2, which paste their results. The only backend
  change in cycle 2 is a format-source swap, and the suites that cover it are the ones I re-ran green above.

**Validators really are the create ones**
- `SourceConfigValidation.rest` and `SourceConfigValidation.sql` are now the bodies that `SourceService.validateRestCreate` and
  `validateSqlCreate` call (see the diff of SourceService.scala). The edit calls the same functions.
- The edit decodes with create's own `restApiConfigPayloadFormat` and `sqlSourceConfigPayloadFormat` (`Formats extends DataSourceProtocol`).
- Live probes against the running backend gave create's own messages:
  - `rowCap` 25001, 1.5 and "10" → `rowCap must be an integer from 1 to 25000`.
  - `pagination.style 'nope'`, `rateLimit.maxRetries 11` and `maxResponseBytes 0` → create's range messages.
  - `DELETE FROM t` → the ReadOnlySqlGuard DDL/DML message.
  - `headers: 5`, `queryParams: {a:1}` and `parameters: [1]` → a 400 naming the key, never a 500.
  - Nothing was clamped.

**C6 secrets**
- The merge base is the unredacted stored `fromDomain(stored)`, not the redacted response form.
- `password` is in `CreateOnly`. Live, `{"config":{"password":"***"}}` returned 400 `password cannot be changed after the source is created`.
- After a live query+rowCap edit:
  - the stored `config->>'password'` was still the original value;
  - the response showed `"password":"***"`;
  - the audit rows were `{"changedKeys": ["query", "rowCap"]}` and `{"changedKeys": ["rateLimit"]}`, which are key names only;
  - `grep -c` of the original password in `.concertino-backend.log` returned 0.
- The re-infer failure log line carries only the exception class name.
- A REST config has no secret fields (`hasSecrets = Set.empty`; auth lives on the Connector), so its read-back is the stored value.

**Owner-only access**
- `findByIdOwned` is the only lookup. Live, these all returned the byte-identical body `{"message":"Data source not found"}` with 404:
  stranger config PATCH, stranger rename, and owner PATCH of an unknown id.
- The editor-grantee case is asserted by SourceConfigEditRoutesSpec through the real ApiRoutes (`bodies.distinct should have size 1`).
- mutations.txt #10 honestly states that the route-level 404 test stays green under an owner-check mutation, because RLS refuses the write.
  The service-level test is the one that proves the owner check. I accept that split.

**"A source without pagination stays without it after an unrelated edit"**
- Spec test: SourceConfigEditSpec "leave a source that has no pagination without it ...".
- Live: a source created without `pagination` got a `rateLimit` edit. The response config had no `pagination` key, and `rowCap`, `headers`
  and `endpoint` were kept.
- The client is dirty-only: the "endpoint-only edit sends only endpoint" test passes, and mutation #12 turns 21 tests red.

**"The next run uses the new values"**
- SourceConfigEditReinferSpec "the next run should read at the new row cap": 1000 rows before the edit, `rowCap: 2000`, then 1500 rows
  (the stub holds 1500). This passed in my run.

**Seam**
- SourceConfigEditRoutesSpec sends the real requests through production `ApiRoutes`. It asserts that each committed response fixture equals
  the normalised real response, and validates both request and response fixtures against the new schemas.
- The frontend (`sourceConfigEditService.test.ts`, `editSourceSettings.test.ts`) and helio-mcp (`updateDataSource.test.ts`) read the same
  `shared-test-fixtures/source-config-edit/` files.
- The request fixtures are test literals the server accepted. They are not server-generated, but they are what the server decodes. This is
  sound.

**Red-first and mutations**
- red-backend.txt (34 failed / 3 passed against a throw-only skeleton), red-frontend.txt and red-mcp.txt all exist.
- mutations.txt records 13 mutations, each naming the tests it turned red. The evaluator independently reproduced #13.
- See the non-blocking note on commit ordering.

**File length**
- Every created or grown non-doc file is at or under 400 lines.
- Over-limit files: ApiRoutes.scala 1198 → 1198 (0 net) and SourceService.scala 511 → 505.
- DataSourceRoutes.scala is 394 → 394.
- No other file crosses 380.

**CLAUDE.md**
- The PATCH line was updated, and the HEL-1012 sentence "There is no config update route" was replaced.

**UI, live on the lane ports (7339/10246) and lane DB, both themes**
- I checked the browser before every UI result: no dialog was open and the page was on port 7339. I left it on about:blank afterwards.
- The REST form in dark: `ref=/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/skeptic-final-1/02-form-dark.png`.
- The confirm in dark: `ref=/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/skeptic-final-1/03-confirm-dark.png`.
- The confirm in light: `ref=/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/skeptic-final-1/05-confirm-light.png`.
- The SQL form in light: `ref=/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/skeptic-final-1/06-sql-light.png`.
- Shared components are used throughout (FormField, TextField, Select, Textarea, KeyValueListField, RestPaginationField). The eyebrow section
  headings match sibling panels. I found no non-token colours in the new CSS. Light and dark are at parity.

**Judgment (e): the danger-toned ConfirmInline for "Save and re-read" is ACCEPTABLE**
- The action is not benign. It re-detects every column type, irreversibly discarding type picks made at create (design D3), and it can break
  downstream steps (C3 is why the confirm exists).
- The codebase already uses ConfirmInline's danger tone for an irreversible setting change that is not a delete: UpsertSourceConfig's
  "Switch to replace".
- The two red-outlined buttons only end up near each other in my screenshots because this source has no schema, so the "Schema not
  available" box with "Delete and re-upload" is showing. A source with a schema does not show that box. Not a required change.

**Residue**
- I deleted everything I created by exact id:
  - sources `18fd3ba7-46b8-4126-9c04-a3b58f0ff84c` and `f375acb6-e2cb-4476-98e4-627f308d1494`;
  - connector `886b7d46-55eb-4bd1-996d-fb23fd9a5659`;
  - users `e4c39460-6b22-4b67-abfc-86c33553ae60` and `0d56bc37-3d66-4d3a-b816-3b497aca9caf` (via buildUserDeleteSql; a re-count returned 0).
- I stopped the servers with stop-servers.sh (`STOPPED ports=7339,10246`).

### Verdict: REFUTE

### Change Requests

1. **The REST edit form shows the connector as a raw UUID.**
   - Where: `frontend/src/features/sources/ui/EditSourceSettingsRest.tsx:52` renders `{stored.connectorId ?? "-"}` under "Connector".
     Screenshot: `02-form-dark.png` (ref above) shows "Connector 886b7d46-55eb-4bd1-996d-fb23fd9a5659".
   - Why it is off-pattern: everywhere else a source's connector appears, it is shown by name. ConnectorSelectField.tsx:47 uses the label
     `${c.name} (${c.kind})`, and its line 88 shows `<strong>{connector.name}</strong>`. PipelineProposalReviewPage loads names through
     `connectorsSlice.fetchConnectors`.
   - The sibling SQL form presents meaningful read-only values (dialect, host, port, database, user).
   - A user picked this connector by name and cannot recognise it by id.
   - Required change: resolve the name from `state.connectors.items`, dispatching `fetchConnectors` when the status is `idle`, as
     PipelineProposalReviewPage does. Render it like the create form, `name (kind)`, and fall back to the id only while loading or when the
     connector is not found.
   - Add a test for the resolved-name and fallback cases.
   - Keep EditSourceSettingsRest.tsx under ~400 lines.

### Non-blocking notes

- **Stale fetchError banner.** After a save that returned fetchError, starting a new shaping save keeps the old "Saved, but the source could
  not be read" banner visible above the new confirm (`05-confirm-light.png`). Clearing the save message when the form is touched again
  would read cleaner.
- **Banner tone.** The fetchError banner uses the error tone even though the edit was saved. Warning would be more accurate, but this matches
  how create presents fetchError.
- **Red-first commit ordering.** The red txt files and the implementation landed in the same commit (52cbfc4fc), so "red committed before
  implementation" (C12) cannot be shown from git history; it rests on the red files' content. The content is detailed and consistent: 37
  tests, 34 red against the described skeleton. I am not asking for a history rewrite.
- **Unreachable branch.** In SourceConfigEditRoutes.scala, the `(Some(_), None)` branch is unreachable in production. It is harmless, and the
  evaluator already accepted it.
