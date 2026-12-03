## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `b7ea7a05b5d0aa7b4323c7a73a68cf1cbd318f2d` against base `a6aaa3a5434628d069f3dea78f8ea367d15b85fa` (resolved live with
`resolve-review-base.sh`). HEAD did not move during the review. Evidence scratch: `/home/matt/Development/helio/.concertino/scratch/HEL-1907/eval1/`.

### Gates (run fresh by the evaluator)

| Gate | Result |
| --- | --- |
| `npm run lint` | exit 0 |
| `npm run format:check` | exit 0 |
| root `jest` (includes helio-mcp) | 125 suites, 1259 tests passed |
| frontend `jest --maxWorkers=3` (full) | 1004 suites, 11325 tests passed |
| `npm --prefix frontend run build` | exit 0. Frontend `typecheck` and helio-mcp `typecheck` also exit 0 |
| `sbt testFull`, 10 shards (`HELIO_TEST_SHARD_INDEX` 0..9 of 10) | 0 failures in 9 shards. Shard 1 had 1 failure, RowCapRunSpec "should be held from before the first page request until the rows exist, one permit per read". That test is on the known-flake list, and a separate `testOnly com.helio.services.pipelines.RowCapRunSpec` run was green (15/15) |
| The 4 new backend specs (`testOnly`) | 37/37 |
| `check:schemas`, `check:openspec`, `check:repo-integrity`, `check:helio-mcp-pack`, `check:scala-quality` | all exit 0. scala-quality only prints its informational soft-budget lines |
| e2e (lane ports 7339/10246, lane DB): `hel1907-edit-source-settings`, plus hel1661, hel1628, hel1648, hel1079, hel1080 and hel1905 for regression | 17/17 passed |

### Judgments on the points the orchestrator raised

- **(a) Frontend red is a compile failure only.** I checked whether the frontend tests can actually fail, using my own mutations in a
  throwaway detached worktree (since removed). Each mutation turned named tests red:
  - `isShapingPatch` always false: 12 failed.
  - `isShapingPatch` always true: 8 failed.
  - Pipeline count dropped from the confirm: 1 failed.
  - Count text suppressed: 1 failed.
  - `fetchError` not shown: 1 failed.
  - 400 message replaced by a generic one: 1 failed.
  - `parseRestPagination` drops `maxRequests`: 7 failed.
  - Row-cap prefill blanked: 3 failed.

  Together with the executor's mutation 12, the frontend suite can fail on wrong behaviour. Accepted.
- **(b) Mutation 10.** `DataSourceRepository.update` (DataSourceRepository.scala:302-319) has no owner predicate and relies on RLS. The
  embedded-Postgres service spec bypasses RLS, so SourceConfigEditSpec "give a stranger and an unknown id the same 404 ..." is the real
  proof of the `findByIdOwned` check. RLS is the second layer, and the real-ApiRoutes test guards the 404 body. Accepted.
- **(c) No connector kind or pending re-check.** `connectorId` is refused as create-only, so an edit can never bring a new connector to
  check. design.md D2.6 moves only the pure rule bodies, and SourceConfigValidation.scala:11-13 states why. If the connector cannot be
  read, a shaping edit shows up as `fetchError`. Accepted, and not a C4 violation.
- **(d) Touched set kept after a fetchError save.** Reproduced live. This is a defect: see Change Request 1.
- **(e) Danger-styled confirm.** No DESIGN.md [mechanical] rule is broken. ConfirmInline is a shared component, and every colour, space
  and type value is a token. DESIGN.md §5 describes ConfirmInline as "for destructive row actions", and in the running app "Save and
  re-read" carries the same red outline as "Delete and re-upload" directly below it, in both themes. Whether a type-re-detecting save
  warrants the danger tone is a [judgment] call, so I defer it to the skeptic. Screenshots:
  `/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/eval1/confirm-dark-1440.png` and
  `/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/eval1/confirm-light-1440.png`.
- **(f) `configEdit: Option[...] = None`.** Production passes `Some` (ApiRoutes.scala:1055). The real-ApiRoutes spec would go red if it
  stopped (mutation 8 shows the same seam failing). The `(Some(_), None)` branch in SourceConfigEditRoutes.scala:163-164 is unreachable
  in production and only exists so the four existing test constructions compile. Non-blocking (see suggestions).

### Phase 1: Spec Review — FAIL

- AC "a decision on the three questions is recorded in the design": PASS (design.md D2-D5, C1-C3).
- AC "the API and the source detail UI support the agreed edits, with validation that matches create": PASS. I confirmed it live:
  - `rowCap: 30000` gives the 400 "rowCap must be an integer from 1 to 25000".
  - `headers: 5` gives a 400 naming headers.
  - `connectorId` gives a create-only 400.
  - `endpoint: null` and `config: {}` each give a 400.
  - An unknown id gives a 404.
  - A rename-only body still returns the data source.
- AC "a source without pagination stays without it after an unrelated edit": PASS (spec test; the merge starts from the stored config).
- HEL-1962 fold-in (rowCap and maxResponseBytes editable, null resets, `SourceReadLimits` stays the single source, next run uses the new
  value, UI + MCP surfaces): PASS.
- C1-C6: honoured. C6 is met because the password is never client-writable, the response masks it as `***`, and audit records key names
  only.
- **Issue 1 (spec divergence).** source-config-edit spec, "Tuning-only save needs no confirmation", and the requirement that the client
  "SHALL send exactly the keys whose controls the user changed". After a shaping save that returns `fetchError`, the form stays open with
  its touched set intact. A later tuning-only edit re-sends the already-saved shaping key, shows the shaping confirm, and promises a
  re-read that the server does not perform. See CR 1.
- **Issue 2 (planning artifact vs implementation).** source-config-edit spec, "A refinement cannot patch config", says the patch-set is
  "refused with a decode error naming the key (... or any key other than name)". For a non-`config` key the implementation deliberately
  does not name it (PatchSetProtocol.scala:147). PatchSetDataSourceNameOnlySpec asserts the opposite of the spec text with
  `ex.getMessage should not include "somethingElse"`. The no-echo behaviour is the sound one, but the spec must say what ships. See CR 2.

### Phase 2: Code Review — FAIL

- CONTRIBUTING [mechanical] rules: there are no inline FQNs (`check:scala-quality` passes). Every new file is at most 273 lines. Grown
  files stay within their limits: DataSourceRoutes 394, SourceDetailPanel 367, PatchSetProtocol 254, helio-mcp sources.ts 332. The
  design.md file-length table holds: SourceService net -6 and ApiRoutes 0 net.
- DESIGN.md [mechanical] rules: the CSS uses only tokens (`--space-*`, `--text-*`, `--weight-*`, `--app-*`, `--control-sm`). Hover rules
  are gated in `@media (hover: hover)`. The form reuses shared components (FormField, TextField, Select, Textarea, KeyValueListField,
  RestPaginationField, TemplateParametersField, InlineError, ConfirmInline). Buttons follow the §5 primary and secondary recipes. Every
  control has an accessible name.
- Security: owner-only through `findByIdOwned`, backed by RLS. The decode error never echoes the value (`$k has an invalid value or type`).
  The re-inference failure log carries only the exception class. The SQL password is merged from storage and masked in the response.
- Tests are meaningful and failable (see (a) and the 12 recorded mutations).
- **Issue 3 (readability, misplaced doc).** PatchSetProtocol.scala:138-143 is `editFormat`'s existing scaladoc ("Hand-written (not
  `jsonFormatN`) so the reader can validate `op`/ ..."). The new doc block and `dataSourceNameOnly` (:144-151) were inserted between that
  scaladoc and `implicit val editFormat` (:153). The result is two consecutive doc comments, and `editFormat`'s doc now sits on the
  wrong definition. See CR 3.
- CR 1 is also a code defect, in EditSourceSettings.tsx:63-65 and useEditSourceSettings.ts:16.

### Phase 3: UI Review — FAIL

Tested live on :7339 against the lane DB with a throwaway user, connector and REST source. All three were deleted afterwards by exact id
(user deleted with `buildUserDeleteSql`).

- Happy path: PASS. The form prefills stored values: page pagination, rowCap 2000, maxRetries 2, headers. A tuning save sends
  `{config:{rowCap:N}}` with no confirm (e2e). A shaping save confirms first, and the PATCH holds only the endpoint.
- Unhappy paths: PASS. `fetchError` shows as "Saved, but the source could not be read: Could not resolve host ...", and a 400 message
  shows on the form.
- Console: no warnings or errors from the UI flows. The only console errors were from my own deliberate 400/404 `fetch` probes.
- Breakpoints 1440, 1100, 768 and 375: no document or form horizontal overflow. At 375 the header actions fit (28 px row). Screenshot:
  `/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/eval1/phone-light-375.png`.
- Light/dark: both render with tokens (screenshots above).
- **Issue 4: the same defect as CR 1, observed.** I reproduced it in the running app and wrote it up step by step in
  `/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/eval1/finding-d-probe.txt`:
  1. Endpoint `/v2/items`, then Save, then confirm: the response is `fetchError` and the form stays open.
  2. Change only Row cap to 2500, then Save: the shaping confirm "Changing this re-reads the source and re-detects its column types."
     appears again.
  3. Confirm: the PATCH body is `{"config":{"endpoint":"/v2/items","rowCap":2500}}`. The server sees the endpoint unchanged, so it does
     not re-read, returns no `fetchError`, and the form closes as if it had succeeded. The source still shows "Schema not available".

  The confirm promised a re-read that did not happen, and the user is never told it did not happen.

### Overall: FAIL

### Change Requests

1. **Rebase the edit form after a saved-with-fetchError response**
   (frontend/src/features/sources/ui/EditSourceSettings.tsx:63-65, frontend/src/features/sources/editSettings/useEditSourceSettings.ts:16).
   The edit is saved at that point, so every touched key is now the stored value. When `result.fetchError` is set, clear the touched set
   (expose a `reset()` from `useEditSourceSettings` that empties `touched`; optionally re-initialise state from `result.source`). A
   follow-up save must then send only keys changed since, with a confirm only if one of those is a shaping key.

   Add a test in EditSourceSettings.test.tsx:
   - `patchMock.mockResolvedValueOnce({source, fetchError: "HTTP 500"})`
   - Edit the endpoint, save, confirm.
   - Then change only the row cap and save.
   - Expect the second call to be `("src-1", {rowCap: N})` and no `/re-detect/` text.

   Mutate the fix away and record the red in mutations.txt. If the owner wants a way to retry the read from the form, that is a separate
   control (the existing "Refresh source" already does it). It must not be a confirm that claims a re-read.
2. **Reconcile the refinement-refusal scenario with what ships**
   (openspec/changes/edit-source-config/specs/source-config-edit/spec.md, Requirement "Config edits are owner-only ...", Scenario "A
   refinement cannot patch config"). Change the THEN to: refused with a curated decode error that names `config` when `config` is
   present; any other extra key is refused without being echoed. That matches PatchSetProtocol.scala:146-147 and
   PatchSetDataSourceNameOnlySpec. Alternatively, name the key in code, but the no-echo choice is the safer one.
3. **Move the new function so `editFormat` keeps its doc**
   (backend/src/main/scala/com/helio/api/protocols/patchsets/PatchSetProtocol.scala:138-153). Place the HEL-1907 doc block and
   `dataSourceNameOnly` above the existing "Hand-written (not `jsonFormatN`) ..." scaladoc, so that scaladoc again directly precedes
   `implicit val editFormat`.

### Non-blocking Suggestions

- SourceConfigEditService.scala:315-320 defines a private `Formats` object with `jsonFormat15(RestApiConfigPayload.apply)` and
  `jsonFormat8(SqlSourceConfigPayload.apply)`. That is a third copy of the formats `DataSourceProtocol` already exposes
  (DataSourceProtocol.scala:481/483, `sqlSourceConfigPayloadFormat` / `restApiConfigPayloadFormat`). Reusing those would guarantee the
  edit decodes with the very format create uses.
- SourceConfigEditRoutes.scala:163-164: make `configEdit` a required constructor parameter (DataSourceRoutes.scala:100) and delete the
  unreachable `(Some(_), None)` branch with its odd `StatusCodes.NoContent` mapping. This touches only the four test constructions.
- The REST form shows the connector as its raw UUID (EditSourceSettingsRest.tsx:52). Showing the connector's name would read better.
  This is a [judgment] call for the skeptic.
- `SourceConfigPatch = Record<string, unknown>` (types/sourceConfigEdit.ts:11) gives up type checking on the patch. A typed
  `Partial<...>` with nullable optionals would catch a mis-keyed control at compile time.
- `IntegerField` is exported from forms/RestReadLimitsField.tsx and imported by the SQL form (EditSourceSettingsSql.tsx:8). A small file
  of its own would make that dependency less surprising.
- (e) The danger-toned confirm for "Save and re-read" is for the skeptic's visual judgment (see screenshots above).
