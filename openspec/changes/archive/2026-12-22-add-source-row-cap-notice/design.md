## Context

`CreateSourceEnvelope.envelope` (backend/src/main/scala/com/helio/services/sources/CreateSourceEnvelope.scala:93) sets
`rowCapNotice` when inference observed more rows than the source's effective cap. REST inference measures the total when
the source is unpaginated (`RestApiConnectorDriver.scala:215`), Google Sheets creates as a REST source through a
connector (`GoogleSheetsSourceForm.tsx:170`, `createRestSource`), and BigQuery measures `r.total`
(`BigQueryConnectorDriver.scala:219`). The schema (`schemas/sources/create-source-response.schema.json`) declares
`rowCapNotice: string`.

The frontend drops it on every web create path:
- `dataSourceServiceCreate.ts:11` `CreateSourceResponse` declares only `source` and `fetchError`.
- `useAddSourceModalHandlers.ts:170` (REST) reads only `source`. `finishCreate` (line 96) pushes a success toast, then
  closes the modal.
- `GoogleSheetsSourceForm.tsx:170-199` reads `source` and `fetchError`. On success it pushes a success toast and closes
  the modal. If the form unmounted mid-create, it pushes a toast and returns.
- `dataSourceServiceBigQuery.ts:8` `CreateBigQueryResponse` has no field for it, and the `createBigQuerySource` thunk
  (`sourcesSlice.ts:130`) returns only `result.source`. Its success toast comes from `toastListeners.ts:129`.

No web surface renders `rowCapNotice` today. HEL-861's D7 rendered the run-time `truncationNotice` verbatim. The MCP
create tools pass `rowCapNotice` through verbatim (`helio-mcp/src/helioApi/sources.ts:283`).

## Goals / Non-Goals

**Goals:** show `rowCapNotice` verbatim after a Sheets, REST or BigQuery create from the web, using an existing
primitive. Type the field on both frontend response shapes.

**Non-Goals:** the edit path, other connector kinds, notice wording, any backend or schema change, and the connector
picker.

## Decisions

### D1. A sticky warning Toast, pushed alongside the existing success toast

Every one of the three paths closes the modal on success, so the notice has to outlive the modal. A warning Toast with
`duration: 0` (DESIGN.md §6 Toast, intents info/success/warning/error; `toastsSlice.ts` treats `duration === 0` as
never auto-dismissing and exempts it from eviction) does that and is already the canonical primitive. The Sheets form
already pushes a `warning` toast when its create finishes after the form is gone, and sticky warning toasts are an
existing pattern (`deniedPipelinesToast.ts`, `usePipelineDraftSettle.ts`, `appliedToast.ts`). DESIGN.md §7 calls toasts
transient. That describes the default auto-dismiss, and `duration: 0` is the sanctioned exception for a message the
user must read: here, a standing advisory about a source that already exists. The message is the server's
`rowCapNotice` string verbatim, so the web user and an MCP caller read the same sentence (HEL-861 D7 principle).

The success toast stays as it is ("Data source "X" created."), because for BigQuery the listener emits it and changing
that wording would need the listener to know about the notice. Two toasts make two separate statements: created, and a
standing advisory.

Alternatives considered:
- **Keep the modal open on a "created, but" state** (like Sheets' `unread` view). This stops the modal closing on a
  successful create for three forms and adds a third state to each. That is heavier and changes the flow, and the
  advisory does not block anything the user does next.
- **A notice on the source detail page.** It would need the advisory stored or recomputed. The server composes it once
  at create and stores nothing, so it would need a backend change. Out of scope.
- **A new notice component.** The brief forbids it, and Toast already covers it.

### D2. One helper builds the toast, three call sites use it

A small pure function (for example `rowCapNoticeToast(notice: string | undefined): ToastInput | null` in
`frontend/src/features/sources/utils/`) returns `{ variant: "warning", message: notice, duration: 0 }` when the notice is
a non-empty string, and null otherwise. The REST handler, the Sheets form (both the mounted and the unmounted branch)
and the BigQuery handler push it when it is not null. This keeps the intent, duration and verbatim rule in one place.

### D3. BigQuery: carry the notice in the thunk's fulfilled `meta`, not in the stored source

`createBigQuerySource`'s payload stays `DataSource`, so the reducer (`sourcesSlice.ts:330`) and the success listener do
not change. The thunk returns `fulfillWithValue(result.source, { rowCapNotice: result.rowCapNotice })` (RTK
`fulfilledMeta`; RTK 2.16.0 is installed, and the thunk config declares `fulfilledMeta: { rowCapNotice?: string }`,
after which every success path must return `fulfillWithValue`). `handleBigQuerySave` stops using `.unwrap()` (it
drops meta), keeps the dispatched action, reads `action.meta.rowCapNotice` when
`createBigQuerySource.fulfilled.match(action)`, and otherwise keeps today's unwrap/error behaviour. The executor confirms
the RTK typing in the installed version. If `fulfilledMeta` cannot be typed cleanly, the fallback is to return
`{ source, rowCapNotice }` and have the reducer and listener read `.source`. Use the fallback only with a stated reason
in the change notes. The `DataSource` in the store never carries the advisory.

### D4. Types follow the schema

`CreateSourceResponse` (dataSourceServiceCreate.ts) and `CreateBigQueryResponse` (dataSourceServiceBigQuery.ts) gain
`rowCapNotice?: string`. It is optional, because spray-json omits an absent `Option` and never sends `null`. AC3 covers
the `rowCapNotice` field only. The existing `fetchError: string | null` declaration (the schema says optional string)
and the missing `inferredSchema` stay as they are. Every caller tests `fetchError` for truthiness, so absent and null
behave the same, and retyping them is unrelated to this bug.

### D5. Proof

- **Red first (jest):** for each of the three forms, a test that mocks the create response with a `rowCapNotice` and
  asserts the notice text is in the toast store (or rendered Toast), committed failing on the base commit. A paired test
  covers the absent-notice case: exactly the success toast and no warning. The Sheets unmounted-mid-create branch gets
  its own case, and so does a Sheets response with only `fetchError`, which pushes no notice.
- **Red first (e2e):** one spec drives each of the three forms in the running app. CI cannot reach Google, and the
  backend's SSRF guard refuses a local REST fixture, so no real over-cap read is possible in e2e. The server never
  sends `fetchError` and `rowCapNotice` together (`CreateSourceEnvelope.scala:91-93`), so every faked create answer
  carries **no `fetchError`**. Otherwise Sheets takes its "created, not yet read" branch and the test can never pass.
  Each form fakes the following:
  - **REST:** `POST /api/sources/infer` is fulfilled with a small field list, as `hel1899-rest-form-pagination.spec.ts`
    does. For `POST /api/sources`, `route.fetch()` sends the request to the real backend so the source row really exists.
    The test then fulfils with that answer's `source`, `fetchError` removed, and a `rowCapNotice` naming a count over
    1,000 added.
  - **Google Sheets:** `POST /api/sources` is handled the same way, with `route.fetch()` and then the real `source`, no
    `fetchError`, and an added `rowCapNotice`. The real backend creates the row and reports a `fetchError` (no grant),
    which the fake drops. The Sheets form needs a connector and grant state to reach Create. Reuse the e2e/support
    helpers the hel514 specs use, and fake only what those helpers already fake.
  - **BigQuery:** `/api/sources/infer` and `/api/sources/test` are fulfilled if the form calls them before Create.
    `POST /api/sources` is handled with `route.fetch()` and the real `source` if the backend creates without reaching
    Google. Otherwise it is fully fulfilled with a source-shaped body. The executor records which applied.
  - Every created source is deleted by exact id, against the lane DB.

  This e2e proves only that the running app shows a `rowCapNotice` it receives. It does not prove that the frontend and
  backend agree on the field. That half is covered by the schema, `CreateSourceEnvelopeSpec` (an over-cap REST read
  yields the field) and the typed frontend response. Do not duplicate it. If any e2e red cannot be produced, say exactly
  why in the PR.
- **Mutation:** drop the push in each call site, and replace the verbatim message with a constant. Each mutation turns a
  test red.
- **UI:** the Toast in light and dark, at desktop and phone, against the running app. At 390px, check how the
  ~150-character notice wraps and that the toast does not collide with the bottom nav.

## Risks / Trade-offs

- **Two toasts at once.** The toast stack is bounded, and sticky toasts are exempt from eviction
  (`toast-surface-behavior`). This is acceptable.
- **A sticky toast needs a dismiss.** That is existing Toast behaviour (its 20px dismiss button).
- **PR #1554 overlap.** `GoogleSheetsSourceForm.tsx` and `googleSheetsFormTestSupport.tsx` are both touched by the open
  PR #1554. Edits stay inside the create `try` block and the test-support mock defaults, away from #1554's `useFeature`
  lines. The PR body names both files.
- **File length.** `useAddSourceModalHandlers.ts` (351 lines) and `sourcesSlice.ts` (346 lines) must not pass 400 lines.
  If either would, split it in this PR.

## Planner Notes

- Self-approved: the sticky warning Toast (D1) and fulfilled-meta for BigQuery (D3). Both are reversible frontend-only
  choices inside existing primitives.
- Driver ruling 2026-12-22: BigQuery folded in. EditSourceSettings goes to follow-up triage at Delivery.
