## Evaluation Report — Cycle 6 (evaluation-6.md)

Reviewed `efc4b4ce01a01a77de1681e3cdcde74f30b58405` against base `c4752535723f43631d372a0e052f1965a4f422f5`, resolved live. The focus was the diff
`dabecc934..efc4b4ce0`, which answers the two change requests of evaluation-5.

Both requests are done. The new Retry brings two small defects of its own.

### Phase 1: Spec Review — PASS

Issues: none. The diff touches only the Sheets form, the shared picker behind an opt-in, their tests and evidence. No file under `backend`,
`schemas`, `helio-mcp`, `shared-test-fixtures` or `.github` changed since cycle 3.

### Phase 2: Code Review — FAIL

Issues: the two change requests below. The commit was made with `-n` and says so, with the reason.

| Gate | Result |
| --- | --- |
| ESLint on the changed files, `format:check`, frontend `typecheck` | Pass |
| Frontend jest: sources, connectors, the Google return | Pass: 95 suites, 874 tests |
| `e2e/hel514-*`, `e2e/hel2181-*`, `e2e/hel527-*` | Pass: 20 of 20 |
| REST guard under its mutation | The recorded run fails as it should: the REST form then shows the Retry banner. I read the log and did not repeat it |

### Phase 3: UI Review — FAIL

Driven on port 5946 with my own Chromium, both themes, 1440x900 and 390x844. The Google pages, the grant and the connector list's delay and failure
were set at the network level. Creates were real. Every row held in all four combinations.

| Case | Result |
| --- | --- |
| Connect while the list loads, or after it failed | Good. The connector comes back selected |
| Connect when a loaded list no longer has it | Good. Nothing is selected on return |
| Failed list | Good. Banner with Retry, no "No … Connector exists yet" |
| Retry fails again, by mouse | Good. One request, focus back on Retry |
| Retry in flight | Good. Retry and Create are disabled, and Enter sends neither request |
| Retry succeeds, by keyboard | The connector is selected and focus is on the picker, but **a false message stays.** Change request 1 |
| User moves to another field while Retry runs | **Focus is taken away.** Change request 2 |
| Enter after that | Good. One source |
| Disconnect, then Connect, while Retry runs | Good. Focus goes to Connect, and the connector comes back selected |
| New connector created while the list loads | Good. It stays selected when the list arrives. If the list fails, the banner shows, and Retry then selects it |
| REST form on a failed list | Same as main: the empty state, no Retry |

**Console:** only the `500` I injected and `429` from my fast reloads.

Evidence, all under `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval6/`:
`retry.txt`, `redo.txt`, `e2e.txt`, and the screenshots `sheet-{phone,desktop}-{light,dark}.png`. In `retry.txt` the rows "CONNECT while failed" and
"CONNECT when gone" pressed Connect before the list had settled. Use `redo.txt` for those two.

### Overall: FAIL

### Change Requests

1. **After Retry succeeds, the form still says the connectors could not be loaded.** Press Create on a failed list, then Retry. The connector is
   selected, and "Your connectors could not be loaded. Use Retry in the Connector field, then try again." stays above an enabled Create. There is no Retry left to
   use. It goes only at the next submit.
   - Cause: `setError` in `GoogleSheetsSourceForm.tsx` (the `!connector` branch) is cleared only by a submit.
   - The same cause keeps "A Connector is required." on screen after the user picks one.
   - Fix: clear that message when a connector resolves or is picked. An error kept apart for the connector and shown only while `connector` is null does both.
   - Tests, red first: the message goes after a successful Retry, and after a pick.
2. **Retry takes focus from the field the user has moved to.** Press Retry, go to Tab and type "Sheet9" while the list arrives. Tab holds "She", and the
   rest of the keys go to the picker. If Retry fails again, focus jumps to Retry in the same way.
   - Cause: `ConnectorSelectField.tsx` remembers at the press that it should refocus, and does not check again when the fetch settles.
   - Fix: refocus only if focus is still lost (`document.activeElement` is `null` or `<body>`), as `GoogleSheetsGrantPanel` already does.
   - Test, red first: focus another field during the fetch and expect it to keep focus.

### Non-blocking Suggestions

- On a fresh form with a failed list, Create says "A Connector is required." The banner above it explains why, so this is only a wording point.

### Critical Path

This is past the execution cycles and the one extra round, so for the human:

- Both defects need a failed connector list. The API does answer `429` under quick reloads, so it can happen, but it is not the normal path. No source is
  lost or duplicated.
- **Change request 2 matters more,** because it drops typed characters. Change request 1 is a wrong message that the next Create clears.
- **Recommendation:** fix both. Each is a few lines in one file, and the re-check can be limited to these two cases. If no further round is granted, they can
  go in the PR body as known defects with a follow-up.
