## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: HEAD 8f571f2f19cf5dfc1eec15ca76f9208d272f84fc (branch bug/connector-list-failure-retry/HEL-2213; the change
dir is untracked planning output). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver
branch=bug/connector-list-failure-retry/HEL-2213`.

### What I verified (with evidence)

- **HEL-514 is in the base.** `git merge-base --is-ancestor 44cef5165 HEAD` gives `included`.
- **The opt-in matches what design.md says.** `ConnectorSelectField.tsx` is 193 lines (`wc -l`). The prop is declared at
  :44, destructured at :53, and gated at :62 as `showFailure = Boolean(retryOnFailure) && (status === "failed" || retrying)`.
  `showEmptyState` at :125 is `status !== "loading" && !loadingSelection && brandConnectors.length === 0`, so it is true when
  the status is "failed". That is the defect. The failure branch renders before the empty branch (:129–:144), so Decision 3
  ("do not reorder") is correct.
- **There are exactly two picker callers.** `git grep -n ConnectorSelectField -- frontend/src e2e` finds no other
  non-test caller:
  - `GoogleSheetsSourceForm.tsx:244`, which passes `retryOnFailure` at :249.
  - `RestApiForm.tsx:70`, which does not pass it.

  `git grep retryOnFailure` finds no use outside those two files and the guard test's comment. BigQueryForm has no
  picker. I found no other source of "Connector yet" or "Create new Connector" in non-test code
  (`git grep -E "Connector yet|Create new Connector|could not be loaded" -- frontend/src`).
- **The HEL-514 guard is as described.** `RestApiForm.failedList.test.tsx` is labelled "GUARD (not a red test)" and pins
  "No REST Connector yet" with no Retry. Replacing it is the right call, because it encodes the defect.
- **Retry keeps the form.** The InlineError Retry is `type="button"` (`InlineError.tsx:89-90`), so it cannot submit the
  AddSourceModal `<form>`. Retry only dispatches `fetchConnectors`. The REST state lives in `useRestSourceForm`, and its
  `reset()` (:141) is not triggered by the connector status. Only `ConnectorSelectField` and the two proposal-review pages
  read `state.connectors.status` from `features/sources`, so a refetch does not remount the form.
- **The fields in the fill test exist and accept input before a connector is chosen.** Method, Query params, Headers, Body
  (when supported), JSON path and Pagination are enabled. Endpoint path and Test connection are `disabled={!connector}`.
  The Name field is in `AddSourceModal.tsx:206-220`. The design's "whatever is enabled before a connector is chosen" is
  accurate.
- **The Sheets submit-time message (`GoogleSheetsSourceForm.tsx:208-212`) is not a REST parity gap.** It applies only when
  a restored `connectorId` exists (an OAuth round trip), and REST has no such state.
- **The e2e design is feasible.** No app-boot code dispatches `fetchConnectors`. The only dispatchers are ConnectorsPage,
  the proposal-review pages, EditSourceSettingsRest (when the status is idle) and the picker (`git grep
  "dispatch(fetchConnectors"`). Opening Add source → REST makes the picker's GET the first one.
- **The spec delta type is right.** No base spec (`connector-brands`, `google-sheets-source-ui`, `datasource-ux-empty-states`,
  `rest-api-connector`) states a failed-list or opt-in requirement. HEL-514's wording lives only in its archived
  change's evaluations and evidence, so ADDED does not contradict an existing requirement. The delta's scenarios cover all 4
  ACs: failure plus Retry, fields kept, empty only after a successful load, every picker the same, and no opt-in.
- **The tasks cover every AC.** AC1 is covered by 3.1–3.3 and 3.5, AC2 by 3.4 and 3.5, AC3 by 2.1 plus the Sheets tests in
  3.7 (`GoogleSheetsSourceForm.form.test.tsx:239` is the existing failure test), and AC4 by 2.1 and 2.2. Red evidence
  comes first (group 1), and a mutation is planned (3.6). The non-goals are explicit and consistent with the proposal. No
  backend, schema or migration change is needed, and none is planned.
- **Placeholders and contradictions.** None found. There are no TODO/TBD items, and the proposal, design and tasks agree.

### Verdict: CONFIRM

### Non-blocking notes

1. **e2e selection is incomplete.** `e2e/support/hel514Sheets.ts:64` drives `getByRole("combobox", { name: "Connector" })`.
   It is imported by `hel514-google-sheets-connector-list`, `hel514-google-sheets-form` **and
   `hel514-google-sheets-return`**. The design's "today" list leaves out `hel514-google-sheets-return.spec.ts`. Include it
   in the run (read-only, per the HEL-2233 overlap). It is also one of main's currently red specs, so read its result in
   that light.
2. **File length.** `AddSourceModal.restApi.test.tsx` is already 382 lines. Put the fill-fail-retry test in a new file (for
   example `AddSourceModal.restApi.connectorFailure.test.tsx`) rather than growing that file past ~400 lines, which would
   force a split in this PR under Fix-in-PR.
3. **e2e route robustness.** "Fulfil GET with 500 once, then fall back" assumes the picker's GET is the first call to
   `/api/connectors` on the page. That holds today, as noted above. Failing every GET until the test clicks Retry would be
   sturdier against an incidental early fetch.
4. **Banner coverage now includes the selected-connector case.** Decision 4's stale-items trade-off now reaches REST. A
   refetch triggered by a status reset to `idle` (`connectorsSlice.ts:187/195`, when an inline source is deleted) that then
   fails would replace a REST picker that already has a connector selected. The form state is kept and the endpoint
   prefix stays. This is acceptable and already disclosed. No action is needed beyond the note.
