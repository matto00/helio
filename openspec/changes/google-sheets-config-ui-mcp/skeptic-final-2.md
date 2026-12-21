## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed `ab185fee25db6f23efff28f23303a1556ebdc59b` against base `c4752535723f43631d372a0e052f1965a4f422f5` (resolved live; `origin/main` has not moved past it).

The product is sound: all three round 1 requests are fixed and I found no functional or visual defect that blocks. One binding repo rule is broken, by a
test file: the new e2e spec is 474 lines. It needs a split, with no product code change.

### What I verified (with evidence)

Evidence root `E` = `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/skeptic2`

**Round 1 requests.** My own Chromium on port 5946, lane database, real backend, 1280 and 390 wide, both themes (`E/a.txt`). Only the connected grant status was stubbed.

| Request | Result |
| --- | --- |
| 1. "Name is required." stays | Fixed. It shows, takes focus to the name field, and goes on the first typed character. "URL is required." from the Text tile is gone after the switch to Sheets |
| 2. Enter does not submit | Fixed. It is a real `<form>`. Enter pressed twice sent exactly one `POST /api/sources`. With no grant, Enter in the name field sent none |
| 3. Read-failure state silent, focus lost | Fixed. One `role="alert"` banner with the server's text, focus in the new group, and Tab goes to Reconnect. No Create button is left |

**Client against the real server.**

- With no grant the form shows Connect and Create is disabled. Connect gets the real `503` and shows "Google Sheets is not available yet.", with focus kept in the panel.
- `startGoogleSheetsGrant` reads `authorizationUrl`, which is what the route and its schema answer.
- Round trip with only the Google legs stubbed: back on `/sources`, one dialog, values and connector restored, saved record gone. The connector used was
  stored without a brand and still lists under Sheets.
- A create with no grant answers the source plus `fetchError`. PATCH without a brand kept `brand: google_sheets`.
- A connector made from the picker with Enter is selected, focus is on the picker, and the outer form was not submitted.

**Ticket and fold-ins, read in the code.** The tile, form, grant step, MCP tool, stored brand, brand-aware create sites, `cd-backend.yml` value, env-vars and
API-contract docs, and connectors README are all there and match the spec deltas. The logo decision, the owner console steps and leftovers (a), (c), (d)
are in `leftovers.md`; (b) is fixed.

**Constraints.** `RestRowShape.scala` is unchanged. No code matches on `fetchError` wording. HEL-527 and HEL-578 are intact, and the BigQuery tile and form
render as before.

**Design.** I looked at the form beside the REST and BigQuery forms in both themes and widths (`E/s-desk-dark.png`, `E/s-desk-light.png`, `E/s-phone-dark.png`,
`E/s-phone-light.png`). Tokens, spacing, field errors and the tile match their neighbours.

| Gate I ran | Result |
| --- | --- |
| Frontend jest: sources, connectors, proposals, app, session (`E/jest.txt`) | 146 suites, 1304 tests pass |
| helio-mcp jest | 127 suites, 1337 tests pass |
| Backend brand, auth shape, Sheets, BigQuery and credential-surface specs (`E/sbt.txt`) | 21 suites, 219 tests pass |
| e2e `hel514-*` and `hel2181-*` (`E/e2e.txt`) | 17 of 17 pass |
| Frontend typecheck; ESLint on every changed TS file | Pass |

I did not run the full backend suite, the full e2e suite or `format:check`.

### Verdict: REFUTE

### Change Requests

1. **Split `e2e/hel514-google-sheets-source.spec.ts` (474 lines, created by this PR).**
   - `CONTRIBUTING.md` line 24 and Follow-ups rule 1 say that a change that pushes a source file past ~400 lines splits it in the same PR, never as a
     follow-up. The driver brief restates this as an owner rule for "a file your PR creates or grows past ~400 lines". `tasks.md` 8.3 is ticked, and it is not true.
   - The repo applies the rule to e2e files: this is the only `.ts` or `.cjs` file under `e2e/` over 400 lines; the next longest spec is 399.
   - Fix: move the shared helpers and stubs (lines 11 to about 98) into a file in `e2e/support/`, and split the tests, for example into the form, the
     connector list after the return, and the round trip with ownership and API. Keep every test title and assertion as it is, so the split is
     behaviour-preserving, and show the same 15 tests passing after it.

### Non-blocking notes

- If the user picks another tile while a Sheets create is still running, the source is created, the dialog stays on the other tile, and nothing is said about
  the result, so a `fetchError` is lost. I saw it once with a 2 s delay on the create. The source is in the list.
- "Tab is required." and "Range is required." mark their fields, but focus stays where it was. The missing name moves focus to its field.
- After the return from Google, focus is on the dialog title, as with any opened dialog.
- `AddSourceModal.tsx` is at 399 lines and `App.tsx` at 395, so the next change to either needs a split.
