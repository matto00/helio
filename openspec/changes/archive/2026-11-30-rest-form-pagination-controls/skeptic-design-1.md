## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 3c2bff1869abacb7f5837a0b5d428bef6462c961 (change dir untracked, no code yet).

### What I verified (with evidence)

- **Scope restatement is genuine.** `.concertino/runs/HEL-1899/events.jsonl` line 3: `escalation.answered`, `answer_source: "human"`, answer `proceed-with-restated-scope` (create form only, no backend change, no migration). ticket.md's restated AC matches it.
- **RestPagination.parse/toJson claims hold** (`backend/src/main/scala/com/helio/domain/connectors/RestPagination.scala`):
  - Per-style key sets are at L57-64. Unknown keys are rejected at L75-78.
  - `reqString` trims and requires non-empty (L121-125). `optString` applies the same rule when the key is present (L126-127).
  - `intOf` requires `isWhole` within lo..hi (L128-131).
  - `maxRequests` is 1..`MaxMaxRequests`=100 with `DefaultMaxRequests`=20 (L45-46, L79). The literals are `startPage` 0..1000000, `pageSize` 1..10000 and `limit` 1..10000 (L92, L94, L98).
  - `toJson` writes back only the present keys, with trimmed strings (L107-119). Because the client trims, "toJson(parse(wire)) == wire" is achievable.
- **Schema bounds match.** `schemas/sources/data-source.schema.json` `$defs.RestPagination` has five `oneOf` variants with `additionalProperties:false`, the same required sets, `minLength:1` strings and the same integer bounds. `$defs.PaginationMaxRequests` is 1..100.
- **All three wire paths share the composer.** `useRestSourceForm.buildRestSourceConfig` (hooks/useRestSourceForm.ts:116-138) is used by:
  - `AddSourceModal.handlePreview` → `inferFromJson` → `POST /api/sources/infer` (AddSourceModal.tsx:140)
  - `handleCreate` → `createRestSource` → `POST /api/sources` (AddSourceModal.tsx:169-171)
  - `RestApiForm` → `TestConnectionAffordance buildConfig` → `POST /api/sources/test`, posted flat (dataSourceService.ts:294-300)
  `RestApiConfigBody` has no `pagination` (dataSourceService.ts:38-66). The conditional-spread idiom exists (L126-136).
- **Infer/test with `pagination`: no 400 risk for valid configs, and no paging.**
  - `RestApiConfigPayload` has `pagination: Option[JsValue]` (DataSourceProtocol.scala:217).
  - `toDomain` calls `validatePagination`, which runs `RestPagination.parse` (L572-602). `inferRest` and `testRest` both go through `toDomain` on the connectorId path (SourceService.scala:341, ~372), so only a malformed config gets a 400.
  - `inferSchema` reads the first page only (`firstPageForInference` → `fetchFirstPage`, RestApiConnectorDriver.scala:446-455). `testConnection` issues one request (L427-436). Only the run-path `fetch(config, maxRows, …)` pages (L511-513).
  - Behaviour change, intended and documented (HEL-1013 D8): with pagination set, infer withholds `observedRowCount` and `looksPaged`/`pagingNotice` (L459-464). The client does not render `pagingNotice`.
  - Precedent: `DataSourceRoutesSpec.scala:1197-1223` already posts infer with `pagination`.
- **D4 seam red-ness.** I traced each drift direction:
  - Client bound changes: the guard (module vs fixture) and the seam case at max+1 both go red.
  - Schema bound changes: the guard goes red.
  - Scala literal changes: the Scala fixture case at min/max goes red, because parse returns Left.
  - Scala constant changes: the limits check goes red.
  - Fixture edits: both consumers read it.
  The design is sound. Scala and jest both have precedents for reading `shared-test-fixtures` (`DeltaAndPctFixtureSpec`, `referenceMarks.guard.test.ts`).
- **D5 feasibility: the design's framing is wrong** (see CR1).
  - `createRestWithConfig` (SourceService.scala:295-314) inserts the row first, then `CreateSourceEnvelope.build` fetches.
  - A blocked or failed fetch is a `Left`, which becomes `fetchError` in a 200 envelope (CreateSourceEnvelope.scala:48-54).
  - `cleaningUpOnFailure` deletes only on a failed Future (SourceService.scala:70-78).
  So create persists the stored config even when the egress guard denies the fetch. The real obstacle to a UI-driven create is the infer gate: `handlePreview` must succeed before the create step is reachable (AddSourceModal.tsx:114-160), and infer fetches. The design asks the executor to "establish whether a REST create from the UI can succeed" and otherwise to fall back to a non-live route spec. That is the wrong question, and it invites an unnecessary downgrade of AC3's "live DB row check".
- **D3 vs DESIGN.md: conflict** (see CR2).
  - DESIGN.md §6 (L583-585) says `FormField` is "the one form-row recipe; new forms use it instead of re-deriving `.xxx__field`".
  - `shared/ui/FormField.tsx` provides label, `(optional)`, hint, error (`role="alert"`) and `errorId`/`hintId` for `aria-describedby` wiring.
  - D3 instead tells the executor to copy the neighbours' `.add-source-modal__field` spacing and error pattern.
  - D3 also claims "the shared field-error pattern the form already uses (aria-invalid plus a described-by error)". That pattern does not exist in this form. RestApiForm has no per-field errors. AddSourceModal only sets `aria-invalid` on the name field and uses one modal-level `InlineError` (AddSourceModal.tsx:87-91, 393, 512).
  - `Select` and `TextField` (with `type="number"` supported, TextField.tsx:6) are correct choices.
- **TestConnectionAffordance gating is unspecified** (see CR3). The component is shared by `SqlTab`, `RestApiForm` and `ConnectorsPage`, and its only input is `buildConfig` (TestConnectionAffordance.tsx:16-25). D2 says its "trigger … call[s] it first" but never says how.

### Verdict: REFUTE

### Change Requests

1. **D5 / task 4.5: replace "establish whether a REST create from the UI can succeed" with the ground truth, and make the live path the plan.**
   - Ground truth: create inserts the `data_sources` row before fetching. A guard-denied fetch returns `fetchError`, and the row remains (SourceService.scala:295-314, CreateSourceEnvelope.scala:48-54, cleanup only on Future failure L70-78). The UI blocker is infer.
   - The plan: the Playwright spec creates its Connector through the API, with a base URL the unchanged egress guard denies. It fulfils only `POST /api/sources/infer` with `route` (after asserting that request's body), and lets the real `POST /api/sources` reach the lane backend (`waitForRequest`, not fulfilled). It then reads `data_sources.config` by exact id in `helio_hel1899`, for a paged source and an unpaged one. Cleanup deletes the source and connector by exact id.
   - Keep the route-spec fallback only if this path is shown not to work, with recorded evidence. Cite the real precedent, `DataSourceRoutesSpec` `routesWith(successConnector(...))`, not `ApiRoutesSpec`, which has no pagination case.
2. **D3: use the shared `FormField`** (DESIGN.md §6) for each pagination row:
   - Wire `label`, `optional`, `hint` (the per-style help line), `error`, and an `errorId`/`hintId` threaded onto the control's `aria-describedby`, with `aria-invalid` on the control.
   - Remove the instruction to copy `.add-source-modal__field` from the neighbours.
   - Correct the false claim that the form already has a per-field described-by error pattern.
   - State whether the section's "Pagination" group is a `fieldset`/`legend` or a heading, so the grouping is accessible.
3. **D2 / task 3.4: specify how the test-connection trigger is gated.** For example, add an optional `validate?: () => boolean` prop to `TestConnectionAffordance` that it calls before `testConnection`, and that defaults to always-true so `SqlTab` and `ConnectorsPage` are unchanged. Task 4.3 adds a test that an invalid paging config sends no `/api/sources/test` request.
4. **Spec/D2 ambiguity on `maxRequests` across style switches.** The spec says "a parameter the user filled for a previously chosen style SHALL never be sent under a different style". D2 keeps one values map, and `maxRequests` is shown for every style. State explicitly whether `maxRequests` is section-level (it survives a switch between real styles and is cleared by "None") or per-style. Add a fixture case and a scenario that pin the choice.

### Non-blocking notes

- The validator, like the builder, should walk only the current style's field table. Otherwise a hidden invalid value under a previous style could block submission. Say so in D1.
- The design's "sending it on infer/test is harmless" claim omits that infer then withholds `observedRowCount` and `pagingNotice`. This is intended per HEL-1013 D8, and worth one clause.
- `wireIfSent` for the non-numeric case: `Number("abc")` is `NaN`, which JSON cannot represent. Keep non-integer fixture cases to finite values (`2.5`, `1e2`).
- With the validator gating preview, the create step cannot see a newly invalid state (the form is not editable after preview). A `validatePagination()` call in `handleCreate` is belt-and-braces, and its errors would not be visible there. That is fine; do not spend tests on it.
