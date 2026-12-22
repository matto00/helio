## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 99190745510dfe4d04d56f3414c6b989b0a6096c. The planning artifacts are untracked in the change dir (`git status`: only `?? openspec/changes/add-source-row-cap-notice/`).

### What I verified (with evidence)

**Round-1 Change Request 1 (the per-form e2e stubbing plan): resolved.**
- (a) Citation. D5 no longer claims hel514 fulfils the create. It says that for Sheets "the real backend creates the row and reports a `fetchError` (no grant), which the fake drops". I checked this against `e2e/hel514-google-sheets-form.spec.ts:95-99` (gate, then `route.fallback()`) and `:113-117`: the real backend answers, and the test expects the "could not be read yet" text.
- (b)/(c) The fake carries no `fetchError`. D5 says it explicitly: "every faked create answer carries **no `fetchError`**". It gives the reason (`CreateSourceEnvelope.scala:91-93`). I confirmed that `fetchError = None` is set on the same branch that sets `rowCapNotice` (lines 91-93). It also names the failure mode it prevents: the Sheets `unread` branch (`GoogleSheetsSourceForm.tsx:191-196`).
- Per-form routes are stated:
  - REST: infer is fulfilled as in hel1899. The create uses `route.fetch()`, and the fulfil keeps `source`, drops `fetchError` and adds `rowCapNotice`. This plan is feasible. `e2e/hel1899-rest-form-pagination.spec.ts:6-9,74` shows that the real REST create answers 201 with a row inserted even when the egress guard denies the fetch, so a real `source` is available to forward.
  - Sheets: the same treatment, reusing the hel514 helpers.
  - BigQuery: `route.fetch()` if the backend creates without Google, otherwise a full fulfil, with the executor recording which one applied. That is bounded and has a stated decision rule, so it is not hand-waving.
- The scope statement is present: "This e2e proves only that the running app shows a `rowCapNotice` it receives ... That half is covered by the schema, `CreateSourceEnvelopeSpec` ... and the typed frontend response."
- Task 1.6 points at the D5 per-form fakes.

**Round-1 Change Request 2 (the fetchError drift against AC3): resolved.**
- D4 now says: "AC3 covers the `rowCapNotice` field only. The existing `fetchError: string | null` ... and the missing `inferredSchema` stay as they are." It gives a reason: every caller tests `fetchError` for truthiness. I confirmed the Sheets form does (`GoogleSheetsSourceForm.tsx:177,192`). The REST handler (`useAddSourceModalHandlers.ts:170`) does not read `fetchError` at all.
- `ticket.md` AC3 was amended to match: "This criterion covers that field only." The ticket and the design no longer leave the evaluator to guess.

**Round-1 non-blocking notes:**
- Note 1 is folded into D1, which cites `deniedPipelinesToast.ts`, `usePipelineDraftSettle.ts` and `appliedToast.ts` and addresses DESIGN.md §7's "transient" wording. The 390px wrap and BottomNav check is in D5 UI and task 3.4.
- Note 2 is folded into D3: `fulfilledMeta` and "every success path must return `fulfillWithValue`".
- Note 3 is folded into D5 and task 1.5 (a fetchError-only Sheets response pushes no notice).
- Note 4 (the server-side discard in PipelineRootWrites/ProposalResolveOps) is a Delivery follow-up, and is correctly not in scope.

**Fresh checks on the current artifacts against the code:**
- Call sites match the design:
  - REST `handleCreate` destructures only `source` and calls `finishCreate` (`useAddSourceModalHandlers.ts:170-175`, `:96-104`).
  - BigQuery uses `.unwrap()` and `finishCreate(created, { toast: false })` (`:236-238`). D3 correctly removes the `.unwrap()` so the meta survives.
  - The thunk returns `result.source` (`sourcesSlice.ts:130-141`).
  - Both response interfaces lack the field (`dataSourceServiceCreate.ts:11-14`, `dataSourceServiceBigQuery.ts:8-11`).
- The helper's types exist. `ToastInput` with optional `duration` is in `toastsSlice.ts:37`, and the sticky/eviction-exempt doc is at `:59`. `features/sources/utils/` exists as the planned location.
- Every AC traces to a task:
  - AC1 → 2.3-2.5 and the spec scenarios.
  - AC2 → 1.5 and the "under the cap" scenario.
  - AC3 → 2.1 and D4.
  - AC4 → D1/D2 (Toast `warning`, no new component).
  - AC5 → 1.2-1.7, committed before implementation.
  - AC6 → 3.4.
- No TBDs. The proposal, design, tasks and spec delta are mutually consistent. Scope matches the driver ruling: EditSourceSettings and the picker are excluded, and the edits stay away from #1554's `useFeature` lines.

### Verdict: CONFIRM

Both round-1 change requests are genuinely resolved in the artifacts, and each resolution checks out against the code. The design can be implemented without guessing.

### Non-blocking notes
- D3's fallback ("return `{ source, rowCapNotice }` and have the reducer and listener read `.source`") would put the shape change in front of `toastListeners.ts:129` and `sourcesSlice.ts:330`. Use it only as the design says, with a stated reason. Round 1 already confirmed the primary path types in RTK 2.16.
- BigQuery e2e: if the real backend needs Google to create, the full-fulfil branch leaves no real row behind. The "delete by exact id" step should then be skipped for that form, not run against a fake id. The executor should record this.
- The envelope's `inferredSchema.pagingNotice` is also unread by the web forms. It is out of scope here and could be raised alongside the other Delivery follow-ups if anyone cares.
