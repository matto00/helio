## Evaluation Report — Cycle 4 (evaluation-4.md)

Reviewed `34ac9f013b663ab50e301ca4b7f3eaf13e1c7cfa` against base `c4752535723f43631d372a0e052f1965a4f422f5`, resolved live. The focus was the diff
`14c9a925c..34ac9f013`, which answers `skeptic-final-1.md`.

### Phase 1: Spec Review — PASS

Issues: none. The change stays inside the skeptic's three requests and five of its notes. No planning text contradicts the new behaviour.

### Phase 2: Code Review — PASS

Issues: none.

- No file under `backend`, `schemas`, `helio-mcp`, `shared-test-fixtures` or `.github` changed since cycle 3, so I did not run the backend suite.
- The submit guard compares `event.target` with `event.currentTarget`, so a submit that React bubbles from a portalled modal is ignored.
- `InlineConnectorSetup` is only rendered in proposal review, never inside the Sheets form. The modal to check here is Add connector.
- `AddSourceModal.tsx` is 399 lines, at the limit. The next change there has to split it.
- The red run shows the new tests failing before the fix.

| Gate | Result |
| --- | --- |
| Root `npm run lint` | Exit 1: the same 24 errors, only in gitignored rendered `scripts/concertino/` files (CON-313) |
| `format:check`, frontend `typecheck`, frontend `build` | Pass |
| Root `npm test` | Pass: 1419 and 13665 tests |
| `e2e/hel514-*`, `e2e/hel2181-*`, `e2e/hel527-*` | Pass: 16 of 16 |
| `openspec validate --strict` | Valid |

The commit was made with `-n` and says so, with the reason.

### Phase 3: UI Review — PASS

Driven by keyboard on port 5946 with my own Chromium, both themes, 1440x900 and 390x844. "Connected" was stubbed; creates, the `503` and Disconnect
were real unless noted. Each result held in all four combinations.

| Check | Result |
| --- | --- |
| Name error | Shown on Enter, focus goes to the name, and it clears when a name is typed |
| Another tile's message | CSV, Text, PDF and Image show "Name is required."; none stays after switching to Sheets. A BigQuery key error clears too |
| Enter with invalid fields, from each of the four fields | No request |
| Enter three times with valid fields, from each field, create held for 0.9 s | One request and one new source each time |
| Enter once the source exists | No request |
| Enter with no grant, from each field | No request |
| Add connector modal, empty then valid submit | The Sheets form sends nothing, the connector is created and selected, and the values stay. Enter then creates one source |
| Read-failure state | One `role="alert"` banner. Focus lands on the group, then Tab goes Reconnect, Disconnect, Close |
| Focus ring | 2 px accent outline in both themes, on the group, the "not available" panel and Connect |
| Focus after the `503` and after Disconnect | Grant panel; Connect button |
| Tab and Range errors | Each field is marked and has its own message |
| "Return to your pipeline" line | Shown after the return, gone once the source exists (start answer stubbed) |
| Add connector spacing | 16 px between fields, for Sheets and for the generic modal on the Connectors page |
| Other tiles | All eight open and accept Enter in the name. BigQuery shows the server's bad-key message |

**Console:** only the expected `503` and the `400` for the bad BigQuery key.

**One false alarm.** On desktop my first script stopped because the Sources page had no "Add source" button. The cause was my fast reloads: the API
answered `429`, and the page showed its own error with Retry (`noadd.txt`). I repeated the steps it missed in a second run (`rest.txt`). That first
script also read errors by `role="alert"`, which plain form errors do not have, so its empty alert lists mean nothing. Use `rest.txt` and `last.txt`
for those rows.

Evidence, all under `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval4/`:
`keys.txt`, `rest.txt`, `last.txt`, `noadd.txt`, `e2e.txt`, and the screenshots `sheet-{phone,desktop}-{light,dark}.png`. In the two light sheets the first
picture was taken before the grant status loaded, so it shows no name error; `last.txt` covers that state.

### Overall: PASS

### Non-blocking Suggestions

- A bad spreadsheet value shows its message, but the field gets no `aria-invalid`, so it has no red border while Tab and Range do.
- The Tab and Range messages are announced once but not linked to their fields. `FormField` takes an `errorId` for `aria-describedby`.
- For the skeptic: the ring around the read-failure group touches its buttons, because the group has no padding.
