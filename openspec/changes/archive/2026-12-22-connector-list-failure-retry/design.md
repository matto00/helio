## Context

`ConnectorSelectField` (`frontend/src/features/sources/ui/forms/ConnectorSelectField.tsx`, 193 lines) is the shared
connector picker. HEL-514 (44cef5165) added `retryOnFailure?: boolean`: with it set, `showFailure = retryOnFailure &&
(status === "failed" || retrying)` renders `InlineError` (variant `banner`, "Your connectors could not be loaded.",
`onRetry` -> `dispatch(fetchConnectors())`) instead of the empty state. Without it, `showEmptyState = status !==
"loading" && !loadingSelection && brandConnectors.length === 0` is true for `status === "failed"` too, so a failed load
reads "No REST Connector yet" plus "+ Create new Connector".

Callers (from `git grep ConnectorSelectField -- frontend/src`, non-test): exactly two.
- `googleSheets/GoogleSheetsSourceForm.tsx:244` passes `retryOnFailure` (line 249).
- `ui/forms/RestApiForm.tsx:70` does not.
`BigQueryForm.tsx` has no connector picker. `EditSourceSettingsRest.tsx` shows the stored connector read-only and
never offers a create, so it is out of scope.

`frontend/src/features/sources/ui/forms/RestApiForm.failedList.test.tsx` is a HEL-514 GUARD pinning the old REST
output ("No REST Connector yet", no Retry). It is now the defect's description and must be replaced.

## Goals / Non-Goals

**Goals:** failure + Retry for every picker caller; empty state only after a successful empty load; opt-in removed;
Retry keeps every typed field (REST form state lives in `useRestSourceForm`, Sheets state in the form component; the
Retry only dispatches `fetchConnectors`, it never remounts the form).

**Non-Goals:** see proposal.md. No change to `connectorsSlice`, the connectors route, the Connectors page, proposal
review, or the edit-source view.

## Decisions

1. **Make the HEL-514 branch unconditional.** `showFailure = status === "failed" || retrying`; delete the prop, its
   JSDoc and the destructured name; delete `retryOnFailure` from the Sheets call site (one line). No caller-level code
   is added. Alternative (default the prop to true) rejected: the ticket says remove the opt-in, and a prop nobody may
   set to false is dead API.
2. **Wording and visuals are HEL-514's, unchanged.** `InlineError` banner, "Your connectors could not be loaded.",
   Retry / "Retrying…", focus rules (focus returns to Retry or to the picker only when it was lost). These already
   follow DESIGN.md's error pattern (`InlineError` in the shared component list, §"UI state patterns"). The REST form
   gains exactly the Sheets look; no CSS change expected. If the banner sits wrongly in the REST form's layout (both
   themes, 375/390 px phone, desktop), fix it in `ConnectorSelectField.css`, not per form.
3. **Empty-state condition keeps its existing terms**; it is simply unreachable while `showFailure` is true because
   the failure branch renders first. Do not reorder branches.
4. **Status "failed" with stale items.** If a later list load fails while items from an earlier load are present, the
   banner still replaces the picker (HEL-514's semantics, unchanged). Not changed here; noted as a trade-off.
5. **Tests.**
   - Replace `RestApiForm.failedList.test.tsx`'s GUARD with behaviour tests (red on the base commit): failed load
     shows the alert + Retry and no "No REST Connector yet" / "+ Create new Connector"; Retry re-requests
     (`fetchConnectors` called twice) and shows the loaded REST connector; Retry failing again keeps failure + enabled
     Retry; a filled-fields test (name/method/query param/header/root selector, whatever is enabled before a connector
     is chosen) that fails the load, retries and asserts every field kept its value. Host the fill test in
     `AddSourceModal` if the name field lives there (check `AddSourceModal.restApi.test.tsx` helpers).
   - Picker-level tests in `ConnectorSelectField.test.tsx` (no prop): failed -> banner; empty successful load -> empty
     state and no banner.
   - Sheets: the existing `GoogleSheetsSourceForm.connectors.test.tsx` failure tests must still pass with the prop
     gone (they are the regression guard for "every form behaves the same"); a mutation that re-adds the opt-in gate
     must turn the REST tests red.
   - e2e: one new spec (`e2e/hel2213-rest-connector-list-failure.spec.ts`) for the REST form at desktop and phone,
     both themes as screenshots: `page.route("**/api/connectors")` fulfils GET with 500 once, then falls back; fill
     fields, see banner, Retry, see the picker, fields intact; plus the empty-list case shows the empty state. Red on
     base. Per-test users (request budget). Do NOT edit `e2e/hel514-*` or `e2e/support/hel514Sheets.ts` (HEL-2233).
   - e2e selection: grep spec bodies and `e2e/support` for `ConnectorSelectField`, "Connector yet", "Connector exists
     yet", "could not be loaded", "Create new Connector", `name: "Connector"` (today: hel1899-rest-form-pagination,
     hel514-google-sheets-connector-list, hel514-google-sheets-form) and run those full files plus the new one.

## Risks / Trade-offs

- Shared files with open PRs: `GoogleSheetsSourceForm.tsx` (PR #1558 edits the create try and one import; PR #1554
  adds `useFeature` lines). Our edit is one prop line at the picker call site; name both PRs in the PR body; merge
  main after #1558 lands, before the final gate.
- Main CI is red on hel514 e2e specs (HEL-2233). A PR CI failure only there is reported, not rerun repeatedly.

## Planner Notes

- Self-approved: no new requirement wording beyond HEL-514's banner; spec delta is ADDED to `connector-brands`
  (the capability whose "Brand-aware create sites" requirement already owns the picker).
- Red-first ordering (driver C12): write the new tests from the Tests group first, run them on the unchanged code,
  commit the verbatim red output as `.txt` under the change dir's `evidence/`, then implement.
- No backend, schema, migration (none planned; Flyway untouched).
