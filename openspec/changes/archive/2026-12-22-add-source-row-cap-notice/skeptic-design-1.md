## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 99190745510dfe4d04d56f3414c6b989b0a6096c (planning artifacts are untracked in the change dir).

### What I verified (with evidence)

- **Premise: only REST (incl. Sheets) and BigQuery produce the notice.** `git grep observedRowCount backend/src/main`
  shows producers only in `RestApiConnectorDriver.scala:215` and `BigQueryTypes.scala:54-55` (fed by the BigQuery
  driver). `CreateSourceEnvelope.scala:93,107-118` composes it. SQL passes through `buildSql` but never measures a
  total. Confirmed.
- **(d) Other web create paths.** `git grep createRestSource|createBigQuerySource|"/api/sources"` over
  `frontend/src`: the only callers are `GoogleSheetsSourceForm.tsx:170`, `useAddSourceModalHandlers.ts:170` (REST),
  `useAddSourceModalHandlers.ts:236` (BigQuery thunk) and `createSqlSource` (dataSourceServiceCreate.ts:220, SQL: no
  notice possible). No web path was missed. Two backend-internal create paths compute the envelope and throw
  `rowCapNotice` away server-side: `PipelineRootWrites.scala:70` (inline REST pipeline root) and
  `ProposalResolveOps.scala:82` (proposal inline REST source). Neither returns it to any client, so they are
  outside "Add source forms". Raised below as a follow-up candidate, not a scope gap.
- **(a) Toast as the primitive.** DESIGN.md §6 lists Toast with a `warning` intent as the canonical primitive.
  `toastsSlice.ts` documents `duration: 0` = never auto-dismiss and `isEvictionExempt` covers it. Sticky warning
  toasts are already precedented: `deniedPipelinesToast.ts:45,63`, `usePipelineDraftSettle.ts:112,120`,
  `appliedToast.ts:14`. DESIGN.md §7 calls toasts "transient feedback ... not a substitute for inline error/empty
  states". This advisory is neither an error state nor an empty state of a view, and all three paths close the modal,
  so an inline notice in the modal could not outlive it. The detail-page alternative needs persistence that the
  server does not provide. D1's choice is sound. (Non-blocking note 1 below.)
- **(b) D3 fulfilled meta in the installed RTK.** Installed `@reduxjs/toolkit` is 2.16.0 (`package.json` of both the
  main and the worktree frontend). `dist/index.d.ts:823` types `fulfillWithValue(value, meta)` only when the thunk
  config declares `fulfilledMeta`. `:879-881` reads it from the config. `:895` then *requires* every success return
  to be a `FulfillWithMeta`. `:1000-1004` intersects the meta into `fulfilled` action `meta`. So D3 is typeable:
  declare `fulfilledMeta: { rowCapNotice?: string }` in the thunk's config generic and return `fulfillWithValue` on
  the success path. The payload stays `DataSource`, so the reducer (`sourcesSlice.ts:330`) and
  `toastListeners.ts:129` are unaffected. `handleBigQuerySave` (`useAddSourceModalHandlers.ts:236`) currently uses
  `.unwrap()`, which discards meta. D3 correctly says the handler must keep the action and `fulfilled.match` it.
- **(c) e2e red plan.** I read `e2e/hel514-google-sheets-form.spec.ts:84-129`, `e2e/hel1899-rest-form-pagination.spec.ts:9,50`
  and `e2e/hel527-bigquery-source.spec.ts:50-80`. There are two defects in D5 (Change Request 1).
- **Types vs the schema.** `schemas/sources/create-source-response.schema.json` declares `fetchError: {type: string}`
  (absent when None, never null; `additionalProperties: false`). The frontend `CreateSourceResponse`
  (`dataSourceServiceCreate.ts:11-14`) and `CreateBigQueryResponse` (`dataSourceServiceBigQuery.ts:8-11`) declare
  `fetchError: string | null` (required, nullable) and omit `inferredSchema`. AC3 says the types "match" the schema,
  which can be read two ways (Change Request 2).
- **Internal consistency.** The proposal, D1-D4, the tasks and the spec delta agree. Each AC maps to a task: AC1→2.3-2.5,
  AC2→1.5, AC3→2.1, AC4→D1/2.2, AC5→1.2-1.7, AC6→3.4. There are no TBDs or placeholders. Scope matches the driver ruling,
  and EditSourceSettings and the picker are excluded. File lengths are 351 (`useAddSourceModalHandlers.ts`), 346
  (`sourcesSlice.ts`) and 327 (`GoogleSheetsSourceForm.tsx`). Task 2.6 guards the 400 limit.
- **Spec delta.** It adds a new requirement beside the existing `Source creation warns that runs will be truncated`
  (`openspec/specs/pipeline-run-truncation-reporting/spec.md:144`). It does not collide with it, and its scenarios
  are testable.

### Verdict: REFUTE

The design is close. D1-D4 are sound. D5's e2e plan, the AC5 red proof for two of the three forms, rests on a
misread precedent. As written, it gives a Sheets e2e that cannot go green after the fix.

### Change Requests

1. **D5 / task 1.6: make the e2e stubbing plan correct per form.**
   - **(a) Fix the citation.** `hel514-google-sheets-form.spec.ts:95` does not fulfil the create. Lines 95-99 gate
     the request and then call `route.fallback()`, so the real backend answers. The spec comment at its line 113 says
     the real backend "has no grant, so the source is created and the read fails". That answer therefore carries
     `fetchError`.
   - **(b) Sheets cannot use "augment the real answer".** D5 says Sheets "cannot create at all without Google". In
     fact it creates, with `fetchError` set. An executor who augments that real answer with `rowCapNotice` keeps the
     `fetchError`. `GoogleSheetsSourceForm.tsx:192-196` then takes the `unread` branch, where task 2.4 pushes no
     notice, so the e2e stays red after a correct fix.
   - **(c) Do not invent an impossible envelope.** The server never sends `fetchError` and `rowCapNotice` together.
     `CreateSourceEnvelope.scala:91-93` sets `fetchError = None` on the only branch that sets `rowCapNotice`.
   - **Required.** For each form, state exactly which routes are stubbed and how:
     - REST: `/api/sources/infer` fulfilled, as `hel1899` does, because the SSRF guard refuses inference against a
       local fixture.
     - All three forms: the create response is built so that `fetchError` is absent, `rowCapNotice` is present, and
       ideally an `inferredSchema` is present, matching the server's real success-over-cap shape. This means either
       `route.fetch()` with `fetchError` deleted, or a fulfil, for every form.
   - **Also required.** Say plainly in D5 that this e2e proves the running-app UI wiring and rendering only. The
     wire-key seam is covered by the schema (`additionalProperties: false`), the backend `CreateSourceEnvelopeSpec`,
     and the frontend types matching the schema. A stubbed envelope that uses the key the frontend reads cannot prove
     that seam.

2. **AC3 / D4: decide the `fetchError` drift explicitly.** AC3 requires the REST and BigQuery create-response types
   to "match" `create-source-response.schema.json`. Read strictly, the existing `fetchError: string | null` does not
   match the schema: the schema has an optional string and says the field is never null. The missing
   `inferredSchema` does not match either. State in D4 one of two things:
   - Bring `fetchError` to `fetchError?: string`. This is safe because the Sheets form only tests it for truthiness
     (`GoogleSheetsSourceForm.tsx:177,192`). Add `inferredSchema?` too, or say why it is left out.
   - Or say that AC3 covers only the `rowCapNotice` key and that the other drift is out of scope.

   Either is fine. The evaluator must not have to guess.

### Non-blocking notes

1. D1: cite the existing sticky-warning precedents (`deniedPipelinesToast.ts`, `usePipelineDraftSettle.ts`) and
   address DESIGN.md §7's "toasts are transient" wording in one sentence. Otherwise a later reviewer will re-raise it.
   At the UI check (3.4), look at how the roughly 150-character server sentence wraps in the toast at 390px, and
   whether it collides with the BottomNav on phone.
2. D3: spell out that the thunk config gains `fulfilledMeta: { rowCapNotice?: string }`. In RTK 2.16 that makes a bare
   `return result.source` a type error (`index.d.ts:895`), so every success path must use `fulfillWithValue`. Under
   `strict` without `exactOptionalPropertyTypes` (frontend tsconfig), `{ rowCapNotice: result.rowCapNotice }` with an
   undefined value typechecks.
3. Mutation list (3.2): add "push the notice on the Sheets `unread`/fetchError branch". That is not a regression the
   tests need to catch, since the server cannot produce it. Instead, consider a jest case that a response carrying
   only `fetchError` pushes no warning-notice toast, which pins AC2 on the unread path.
4. Follow-up candidate (do not widen): `PipelineRootWrites.scala:70` and `ProposalResolveOps.scala:82` create REST
   sources and discard `rowCapNotice` server-side, so an agent-proposed or inline pipeline-root REST source over the
   cap is created silently. Raise it at Delivery alongside EditSourceSettings.
