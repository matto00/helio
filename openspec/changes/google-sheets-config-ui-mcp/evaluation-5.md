## Evaluation Report — Cycle 5 (evaluation-5.md)

Reviewed `dc04e307430ced0b049e473e61119a9a161e214c` against base `c4752535723f43631d372a0e052f1965a4f422f5`, resolved live. The focus was the diff
`34ac9f013..dc04e3074`.

The reported defect is fixed, and so are the three notes from evaluation-4. Two gaps remain in the same place: what happens to a restored connector
while the list is loading, and when it fails to load.

### Phase 1: Spec Review — FAIL

Issues: change request 1. The spec's "Grant handoff and return" says the form saves "the chosen connector" and returns with it.

### Phase 2: Code Review — PASS

Issues: none beyond the change requests. No file under `backend`, `schemas`, `helio-mcp`, `shared-test-fixtures` or `.github` changed since cycle 3.
Both commits were made with `-n` and say so, with the reason.

| Gate | Result |
| --- | --- |
| ESLint on the changed files, `format:check`, frontend `typecheck` | Pass |
| Frontend jest: sources, connectors, proposals, pipelines, the Google return | Pass: 431 suites, 4589 tests |
| `e2e/hel514-*`, `e2e/hel2181-*`, `e2e/hel527-*` | Pass: 18 of 18 |

### Phase 3: UI Review — FAIL

Driven on port 5946 with my own Chromium, both themes, 1440x900 and 390x844. The Google pages, the grant status and the connector list's delay,
failure and emptiness were set at the network level. Creates were real. Every row held in all four combinations.

| State after the return | Result |
| --- | --- |
| List delayed | Good. Create is disabled, a forced click and Enter in all four fields send nothing, and the picker says "Loading your selected connector…" |
| List then loads | Good. The connector is selected, Create is enabled, and Enter creates one source |
| List delayed, Google refused, Connect pressed again | **Fails.** The connector is lost. Change request 1 |
| List failed | **Fails.** The form says two opposite things. Change request 2 |
| List loaded, connector gone | Good. The picker offers to create one, and Create says "A Connector is required." |

Field links and names:

- The name input is still found by the accessible name "Source name", from its visible label.
- The name, Spreadsheet, Tab and Range errors each set `aria-invalid` and are linked to their field. Name and Spreadsheet clear on edit.
- The read-failure group has 8 px of padding, so its focus ring no longer touches the buttons.

REST form: `RestApiForm` does not pass `loadingSelection`, so its picker follows the same path as before. Its delayed, loaded and failed texts are the old ones.

**Console:** only the `500` I injected, and `429` answers from my fast reloads. Those stopped the first desktop run early. I repeated its missing rows
with pauses (`list-desktop.txt`).

Evidence, all under `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval5/`:
`list.txt`, `list-desktop.txt`, `e2e.txt`, and the screenshots `sheet-{phone,desktop}-{light,dark}.png`.

### Overall: FAIL

### Change Requests

1. **Pressing Connect while the list loads drops the chosen connector.** `GoogleSheetsSourceForm.tsx:114` saves `connector?.id ?? null`, which is
   `null` until the list resolves the restored id.
   - Seen: return with `access_denied` and a slow list, press Connect again, come back connected. The picker says "Select a Connector…" while the toast
     says "Your form is back as you left it."
   - Fix: save `connectorId`.
   - Test, red first: with a restored id and a pending list, Connect saves that id.
2. **A failed list tells the user the connector does not exist.** `ConnectorSelectField.tsx:92` shows the empty state for a failed load. The form reads "No
   Google Sheets Connector exists yet. Create one", and after Create also "Your connectors could not be loaded. Reload the page and try again."
   - The first text is false and leads the user to make a duplicate connector. The second appears only after a click, and following it loses the
     form: after a reload the modal is closed and the saved values are used up. Closing and reopening the modal does not load the list again either.
   - Fix: on a failed load, show the failure in the picker instead of the empty state, with a Retry that dispatches `fetchConnectors`. `InlineError`
     with `variant="banner"` and `onRetry` does this. The restored id then resolves by itself. Change the Create message so it no longer asks for a
     reload.
   - Test, red first: a failed list shows the failure and not "No … Connector yet", and Retry selects the restored connector.
   - The REST form has the same false text on main today. Fixing the shared picker fixes both and is the simpler change. If REST must stay as it is,
     limit this to the Sheets form and say so.

### Non-blocking Suggestions

- `AddSourceModal.tsx` is still at 399 lines. The next change there has to split it.

### Critical Path

This is past the three execution cycles, so for the human:

- **Change request 1 matters most.** It breaks a spec sentence, and the fix is one word plus a test.
- **Change request 2** needs a failed request to show. The API does answer `429` under quick reloads, so it can happen.
- **Recommendation:** one more small round limited to these two, then a short re-check of the return flow. Neither touches the backend. No data is lost
  or duplicated without the user pressing a button, so if the owner prefers to merge now, both can be accepted as known defects.
