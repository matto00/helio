## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 3c2bff1869abacb7f5837a0b5d428bef6462c961. The change dir is untracked and no code exists yet.

### What I verified (with evidence)

- **Scope.** `.concertino/runs/HEL-1899/events.jsonl` has `escalation.raised` on line 2 and `escalation.answered` on line 3, with the answer `proceed-with-restated-scope` (create form only, no backend change, no migration, edit config filed separately). ticket.md's restated AC, proposal Non-goals and constraint C9 all agree with it. Every AC (1-4) maps to tasks:
  - AC1 → 3.3, 3.5, 4.3
  - AC2 → 3.1, 4.1, 4.2, 4.4
  - AC3 → 3.3, 4.1, 4.4, 4.5
  - AC4 → 4.6
- **Round-1 CR1 (D5 live path): addressed in substance.**
  - Ground truth re-checked. `SourceService.scala:295-314` inserts first (`dataSourceRepo.insert(...).flatMap`). `CreateSourceEnvelope.build` turns an `inferSchema` `Left` into `fetchError` in a successful response, so the row persists.
  - The stored config carries pagination via `DataSourceProtocol.scala:620` (`c.pagination.map(RestPagination.toJson)`). Inbound parsing is at L575.
  - The UI blocker is infer. `AddSourceModal.handlePreview` calls `inferFromJson` before `setStep("preview")`.
  - Feasibility of step 1 (a guard-denied Connector created through the API) has a precedent: `e2e/support/state-surface-contrast-guard.ts:672-678` posts `/api/connectors` with `baseUrl: "https://guard-connector.invalid"`.
  - D5 and task 4.5 now make the live path the plan. The fallback needs recorded evidence, and the precedent citation is `DataSourceRoutesSpec`.
- **Round-1 CR2 (FormField): addressed.**
  - D3 now uses the shared `FormField` with `label`, `optional`, `hint`, `error`, `errorId` and `hintId`. The false claim about an existing pattern is corrected, and the group is a `fieldset`/`legend`.
  - The props exist: `FormField.tsx` has `errorId`/`hintId`, and `Select.tsx` has `ariaInvalid`, `ariaDescribedBy` and `id`. `TextField` spreads native input attributes, so `aria-*` and `id` pass through.
- **Round-1 CR3 (test gating): addressed.** D2 and task 3.4 add an optional `validate?: () => boolean` to `TestConnectionAffordance`, defaulting to always-true and passed by RestApiForm only. Task 4.3 asserts that no `/api/sources/test` request is sent. The current prop shape in `TestConnectionAffordance.tsx:16-25` confirms this is additive.
- **Round-1 CR4 (maxRequests across switches): addressed.**
  - D1 states that `maxRequests` is section-level: it survives a switch between real styles, and "None" clears it.
  - The spec adds the scenario "Max requests survives a style switch and is cleared by no paging". Tasks 2.1 and 4.3 pin it.
  - This is consistent with the parser: `commonKeys` includes `maxRequests` for every style (`RestPagination.scala` keysByStyle), so it never produces an unknown-key rejection.
- **Round-1 non-blocking notes: folded in.**
  - The validator walks only the current style (D1).
  - The infer `observedRowCount`/`pagingNotice` withholding is noted (D5).
  - Non-integer fixture values are finite only (task 2.1).
- **Spec delta vs parser.**
  - Required fields match `reqString`/`reqInt`: `nextUrlPath`, `cursorPath` + `cursorParam`, and `limit`.
  - Bounds match the `optInt`/`reqInt` literals: maxRequests 1..100, startPage 0..1000000, pageSize 1..10000, limit 1..10000.
  - The trim rule matches `reqString`. `toJson` writes back only the present keys, which makes "server writes back exactly the object the client sent" achievable for trimmed input.
- **Seam design (D4).** Fixture `shared-test-fixtures/rest-pagination-form.json` is consumed by both jest and Scala, plus a GUARD test against the schema. The drift directions were traced in round 1. Nothing in the revised D4 weakens that.
- **No placeholders or TODOs.** There is no internal contradiction between proposal, design, tasks and spec. Standing constraints C1-C12 are present in tasks.md.

### Verdict: CONFIRM

### Non-blocking notes

- D1 states the "walks ONLY the current style's fields" rule twice (once for the builder, once for the validator). This is harmless duplication.
- Integer parsing uses `Number(trimmed)`. `Number("0x10")` is 16, so hex text would be accepted and sent as 16. The server accepts that and the native number input does not produce it, but a strict decimal regex (or a fixture case) would make client acceptance exactly the server's numeric grammar, not a superset. Optional.
- The spec scenario "tries to preview or create" covers a create path that is unreachable while the form is invalid, because the form is locked after preview. D2 already accepts this; there is no need to test it.
- Task 4.5: the guard-denied `.invalid` host makes the create's fetch fail, so the create returns `fetchError`. The e2e should assert the stored row, not a success toast. The client's `finishCreate` path is followed either way.
