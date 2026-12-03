## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD a6aaa3a5434628d069f3dea78f8ea367d15b85fa (planning artifacts untracked in the change dir).
The owner rulings C1-C6 are not reopened. This report judges whether the design implements them soundly and whether
the plan can be built and checked.

### What I verified (with evidence)

- **Cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/edit-source-config/HEL-1907`.
- **(a) D2 merge reuses the create validators and cannot drop a key. HOLDS.**
  - `RestApiConfigPayload.fromDomain` (SourceConfigPayloads.scala:191-207) maps all 13 `RestApiConfig` fields
    (SourceConfigs.scala:34-51). `SqlSourceConfigPayload.fromDomain` (:90-100) maps all 8 SQL fields, including the
    plaintext stored `password` (`DataSourceConfigCodec.encodeSql` writes it as is).
  - So a merge that starts from the stored domain value keeps every key the patch does not name. The SQL password is
    never read from the client.
  - `toDomain` (:162) runs the pagination, rateLimit and range checks. `toDomainStored` (:166) is type-only. Running
    `toDomain` on the merged payload is the create rule.
  - `validateSqlCreate` (SourceService.scala:83-88) runs `toDomainChecked`, `ReadOnlySqlGuard`, `validateConfigShape`
    and `checkConfigEgress`. `validateRestCreate` (:118) runs `toDomain`, `rejectBodyOnSafeMethod`,
    `checkConnectorKind` and `checkConnectorPending`. Both take request types, so the "shared helper" note in D2.5 is
    needed and correct.
  - An undecodable stored row cannot be silently overwritten:
    - REST: the sentinel `__malformed__` connectorId (DataSourceRepository.scala:72) fails `toDomain` with "Connector not found".
    - SQL: the degenerate config (DataSourceConfigCodec.scala:88, dialect `""`) fails `validateConfigShape`.
    - Both are refused with a `400`, so nothing is written.
- **(b) Editing `endpoint` cannot change the host. HOLDS.**
  - `RestRequestComposer.joinUrl` (RestRequestComposer.scala:17-22) always leaves the connector `baseUrl` as the prefix.
    `@evil.example/x` becomes `https://api.host/@evil.example/x`, and `//evil.example/x` becomes
    `https://api.host//evil.example/x`. The host stays the connector's in both cases.
  - `RestRequestIssuer` (:41) runs `ContentSourceSupport.validateAndResolve` on the final URI before every issue.
  - Create already accepts any endpoint, so an edit adds no new capability.
- **(c) Keeping `UpdateDataSourceRequest` unchanged keeps refinements name-only. HOLDS for storage, NOT for "refused".**
  - PatchSetProtocol.scala:199 decodes a dataSource update patch with `convertTo[UpdateDataSourceRequest]`, which is
    `jsonFormat1` (DataSourceProtocol.scala:539). spray-json ignores unknown keys, so a refinement carrying `config`
    today is silently dropped, not refused.
  - The spec scenario "A refinement cannot patch config ... it is refused" and task 2.5 "refused" have no mechanism
    in the design. See CR3.
- **(d) D4 response shape:**
  - The polymorphic response (the create envelope only when `config` is present) is coherent.
  - `CreateSourceEnvelope.build` (CreateSourceEnvelope.scala:33-73) is reusable as described: on `Left` it returns
    `fetchError` and writes no schema; on `Right` it calls `upsertInferredSchema`.
  - No schema for `CreateSourceResponse` exists in `schemas/` (`grep -rl "rowCapNotice\|fetchError" schemas` printed
    nothing). D9's "add one if none exists" therefore has a known answer. See CR7.
- **(e) A stored over-ceiling limit blocks a config edit. Sound.**
  - `toDomain` on the merged payload refuses it, naming the field. A patch that also sets a valid value passes. A
    rename does not touch config.
  - The REST UI has no row-cap control (CR1), so in the UI this state could never be fixed. CR1 covers that.
- **(f) File lengths. NOT planned soundly.** Measured with `wc -l`:

  | File | Lines | Change the plan needs | Planned |
  | --- | --- | --- | --- |
  | ApiRoutes.scala | 1198 | wiring for the new service | not named in the plan |
  | DataSourceRoutes.scala | 394 | route wiring, ~402+ | not addressed |
  | SourceService.scala | 511 | helper extraction | not named |
  | DataSourceService.scala | 1531 | none | task 2.4 says "beyond wiring" |
  | DataSourceProtocol.scala | 653 | none | not touched (good) |
  | frontend `types/dataSource.ts` | 377 | new request type | not addressed |

  `DataSourceRoutes` is built at ApiRoutes.scala:1055. Its PATCH handler is at :151-157. See CR6.
- **Frontend ground truth:**
  - `useRestSourceForm.buildRestSourceConfig` (useRestSourceForm.ts:161-186) has no `rowCap`, `maxResponseBytes` or
    `rateLimit`. `grep -rln "rowCap\|maxResponseBytes\|rateLimit" frontend/src/features/sources` returned no files.
    `SqlTab.tsx` has no rowCap either.
  - The composer is lossy:
    - it trims endpoint and body;
    - it emits `parameters` only for detected `{{name}}` placeholders;
    - it collapses duplicate header keys;
    - it emits `bodyContentType` only when a body is present.
  - The REST create UI passes user-reviewed `fields` overrides (AddSourceModal.tsx:178-182). `CreateSourceEnvelope.build`
    applies them when it writes `inferred_schema`.
- **Paging warning:** HEL-1901 stores `paging_warning` per REST source, cleared only by a newer run observation
  (DataSourceRepository.scala:108-125). The messages (PagingEarlyStop.scala:15-23) tell the user to "set pageSize ... or
  lower" or "Check the next-page path". Those are exactly the edits this ticket enables, and SourceDetailPanel.tsx:236
  shows the warning in the same panel.
- **Spec deltas:**
  - The MODIFIED headers match existing requirements: datasource-edit-delete:102, mcp-edit-in-place-tools:9, and
    source-read-limits:30 and :119.
  - The MODIFIED source-read-limits text keeps every original scenario (checked with a diff).
- **MCP:** `update_data_source` lives in writeEdits.ts:124-139 (266 lines). The shared bounds `rowCapSchema` etc. are
  in tools/restDataSourceSchema.ts. D8 is feasible.

### Verdict: REFUTE

The core backend design (D1, D2, D5, D6) is sound and grounded. The UI half and several contract details are not yet
buildable without guessing, and two cause the data loss the ticket forbids.

### Change Requests

1. **Name the surface for every editable field. The REST UI scenario cannot be built as designed.**
   - D7 says the REST edit "reuses `RestApiForm` with `useRestSourceForm(initial)`". That form has no `rowCap`,
     `maxResponseBytes` or `rateLimit` control (useRestSourceForm.ts:161-186), and `SqlTab` has no rowCap.
   - Yet the spec scenario "Save sends only changed keys" has the owner change "only the row cap" on a REST source.
     HEL-1962's AC also says "State which surfaces change (UI, helio-mcp)".
   - Add a table to design.md: each C1 field by surface (backend API, source-detail UI, helio-mcp). For each field
     shown in the UI, add a task that adds the control. Planned: REST rowCap and maxResponseBytes. Decide whether
     REST rateLimit gets a control too.
   - Name the components or files, with their line budgets.
   - Fix the spec scenario to match.

2. **Specify how the client diff avoids spurious and destructive keys.**
   - As written, D7 "diffs against the loaded config" using a composer that is lossy and lacks the tuning keys. Two
     failures follow:
     - (a) Untouched keys get sent changed. Unreferenced `parameters` are dropped, duplicate headers collapse, and
       untrimmed values are trimmed. This silently drops stored values the user never edited, which defeats the
       "never drop a key the request did not name" brief at the client.
     - (b) An untouched form shows a shaping diff, which triggers a re-infer and the C3 confirm for no reason. If the
       diff runs over the whole object, stored `rowCap`/`rateLimit`/`maxResponseBytes` come out as `null`, which
       resets them.
   - Fix the rule in design.md: a key is sent only if the user changed its control (per-control dirty tracking, or a
     per-key compare limited to keys the form owns and normalizes the same way both sides). Add these tests to 1.2:
     - open Edit settings and save with no change: no request (or `{}`) and no confirm;
     - on a source with a stored rowCap, rateLimit and unreferenced parameters, an endpoint-only edit sends
       `{config: {endpoint}}` and nothing else.

3. **Refinement "refused" has no mechanism.**
   - Today `convertTo[UpdateDataSourceRequest]` (PatchSetProtocol.scala:199, `jsonFormat1`) silently ignores `config`.
     A test of "config unchanged" passes before any change, so it is not red.
   - Decide one of two options and write it into D1, task 2.5 and the spec scenario:
     - (i) Refuse: a `curatedDecodeError` when a dataSource update patch carries any key other than `name`, in
       PatchSetProtocol.scala (245 lines). That test is red first.
     - (ii) Keep ignoring: restate the scenario as "ignored; config unchanged" and label the test a guard, not a red
       test.

4. **Decide what a config edit does to a stored paging warning.**
   - The HEL-1901 warning tells the user to change pageSize or the next-page path. After they do that through this
     feature, the same panel keeps showing the old advice until the next run.
   - Record the decision in design.md, with a scenario and test. Two options:
     - Clear `paging_warning` on a `pagination` (or `rowCap`) change. Set `paging_observed_at` to the edit time, so an
       older in-flight run's observation cannot bring it back; `applyPagingObservationsInternal` already guards on
       newer-than.
     - Or state that it persists until the next run, and how the UI says so.

5. **Wrong-typed non-raw keys must be a `400` naming the field, not a `500`.**
   - D2 decodes the merged `JsObject` into `RestApiConfigPayload` inside the service. `headers`, `queryParams`,
     `parameters`, `method`, `body`, `endpoint`, `rootSelector` and `query` are typed fields, so e.g. `headers: 5` or
     `queryParams: "x"` throws `DeserializationException` there, outside the route unmarshaller.
   - Specify that this decode failure maps to `400` naming the field. Add a spec scenario and a 1.1 test for at least
     one typed key (e.g. `headers: 5`), alongside the existing raw-JsValue `maxResponseBytes: "big"` case.

6. **Give a concrete file-length plan for every pre-existing file the change touches.**
   - CONTRIBUTING.md:24: growing a file already over ~400 lines, or pushing one past it, means splitting in this PR.
     The owner rule also says fix it in the causing PR.
   - "Only wiring lines in old files" does not meet that rule, and task 2.4's "does not grow beyond wiring" contradicts
     it.
   - List each touched file with its current size and planned net delta:
     - ApiRoutes.scala (1198): constructing or injecting the new service;
     - DataSourceRoutes.scala (394): the polymorphic PATCH handler. Planned: e.g. move the PATCH route into a new
       `SourceConfigEditRoutes`, or keep the file at 400 or under;
     - SourceService.scala (511): the shared helper goes into a new file with no net growth;
     - DataSourceService.scala (1531) and DataSourceProtocol.scala (653): zero net growth;
     - frontend `types/dataSource.ts` (377);
     - SourceDetailPanel.tsx (346).
   - Each over-limit file must stay at zero net growth or be split. Each under-limit file must stay at about 400 or
     under.

7. **Contract: commit to the response schema and say what the seam asserts.**
   - No `CreateSourceResponse` schema exists. Replace "add one if none exists" with the file to add, e.g.
     `schemas/sources/create-source-response.schema.json`, bound by `check-schema-drift`.
   - State what the frontend and MCP seam tests assert against the `shared-test-fixtures/source-config-edit/` files.
     Planned: the client-built PATCH body deep-equals the fixture request the backend accepted, and the client's
     response handling parses the fixture response. "Read them" alone can pass without checking anything.

8. **Decide whether re-inference keeps the field overrides chosen at create.**
   - The REST create UI sends user-reviewed `fields` overrides (AddSourceModal.tsx:178-182). They are baked into
     `inferred_schema` by `CreateSourceEnvelope.build`.
   - D3 calls `build` with no overrides, so a shaping edit silently resets display names and chosen types for columns
     that still exist. That changes what downstream pipelines see.
   - Decide one of two options in D3, with a test:
     - carry forward the stored field's display name and type for fields that still exist;
     - or reset them deliberately, with the reason recorded and the UI confirm text saying so.

### Non-blocking notes

- D3: if `inferSchema` fails with an exception rather than a `Left`, the edit is already saved but the PATCH would be
  a 500. Recover it to `fetchError` (create uses `cleaningUpOnFailure`; the edit has no row to roll back).
- D2.6: say explicitly that `name` in a name+config body goes through `validateUpdate`, and that both are written in
  one `dataSourceRepo.update`.
- An undecodable stored REST row is refused with "Connector not found" (from the sentinel). A clearer message would
  help, but it is safe as is.
- D8: say what `update_data_source` returns for each case (DataSource vs the create envelope), and type it in
  helioApi.ts.
- An empty `config: {}`: define it (no-op envelope, or `400`).
