## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed `eb44fac8bce989f5f387d7884aa5a02823229cfe` against base `a7ba9e3e5c4b786e6d56dd9499bad7db9edaab4f` (resolved live).
Task 0.3 (merge of HEL-527) is open on purpose and was not judged. A short re-check of the merged tree and the full `sbt testFull` are owed then.

### Phase 1: Spec Review — PASS

Issues: none.

- Acceptance criterion 1 now holds up to Google's own consent page, which no test here can pass.
- The `InlineConnectorSetup` spec text and README now match the code.
- `RestRowShape.scala` is untouched. Nothing in the UI or the MCP tool matches on `fetchError` wording.

### Phase 2: Code Review — PASS

Cycle 1 change requests, each checked in the code and in the running app where it shows:

| CR | Result |
| --- | --- |
| 1 Connect | Fixed. The service reads `authorizationUrl` and treats anything but an `https://accounts.google.com/` URL as a failed start. The frontend stub and the backend route spec both validate against `google-oauth-start-response.schema.json`. |
| 2 Second source | Fixed. After a `fetchError`, a tile switch and back shows empty fields. Clicking Create sent nothing, and one source existed in all four theme and width combinations. |
| 3 Text | Fixed. The unread state no longer says "is connected", and the connector note says the source reads with the connected account. |
| 4 `InlineConnectorSetup` | Fixed by implementing the three behaviours, with tests. |
| 5 Small fixes | Done: import order, unused `notice`, names. |

**Stub audit, spot-checked against the live backend and the route code. The executor's claim holds for what I checked.**

| Answer | Real shape |
| --- | --- |
| Grant status | `{"connected":false}` |
| Start, not configured | `503 {code: GOOGLE_SHEETS_UNAVAILABLE, message}` |
| Start with a personal access token | `403 {code: SESSION_REQUIRED, message}` |
| Connector list | `{items}`, and a Sheets connector reads `pending: false`, as the MCP fake says |
| Source create | `{source, inferredSchema?, fetchError?, rowCapNotice?}`, absent fields omitted |
| Brands | Pinned to the shared fixture by the backend route spec |

I also ran the real MCP handler twice against the lane backend. It reused the one connector both times, returned `fetchError` and the grant note, and
had no credential or token key in the result.

Gates I ran:

| Gate | Result |
| --- | --- |
| Root `npm run lint` | Exit 1, only in the gitignored rendered `scripts/concertino/` files (CON-313) |
| `format:check`, frontend `typecheck`, frontend `build` | Pass |
| Root `npm test` | Pass: 1412 and 13641 tests |
| Backend: grant, connector, brand and credential-surface specs | Pass: 22 suites, 164 tests |
| `e2e/hel514-*`, `e2e/hel2181-*` | Pass: 9 of 9 |
| `openspec validate --strict` | Valid |

**Correction to evaluation-1.** It said no commit message mentions a skipped hook. That was wrong: my search missed the wording. Commits made
with `-n` say so and give the reason (CON-313, or docs and evidence only).

### Phase 3: UI Review — PASS

Driven on port 5946 with my own Chromium, both themes, 1440x900 and 390x844.

- **Connect with the stubbed real shape:** the browser reached the Google URL and came back to the filled form in all four combinations.
- **Connect with the real start answer:** I restarted the lane backend with the grant configured. The browser went to
  `https://accounts.google.com/o/oauth2/v2/auth` with the read-only scope, the configured redirect URI and a state. Only that host was routed; no
  request reached Google. The real callback with `error=access_denied` then returned to `/sources` with the form restored and the curated message.
- **Edit connector modal** (phone in both themes, desktop dark): no masked placeholder, no Replace button, and a line saying it holds no credential.
- **Add root on a phone** (both themes): returns to the same pipeline with the values and the "return to your pipeline" line.
- No console errors in the round-trip flows.

Evidence:
- `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval2/ui-c2.txt`
- `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval2/real-c2.txt`
- `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval2/real-c2b.txt`

### Overall: PASS

### Non-blocking Suggestions

- `selectBrand` also runs when the already selected tile is clicked. In the unread state that makes the Source name field editable again, with no effect.
  An early return when `id === brandId` fixes it. Seen in the code, not tried in the browser.
- design.md Context still says the callback "redirects to `/?googleSheets=<status>`". It describes the state before D12; a word saying so would help.
- For the skeptic: on a phone the toast covers the unread state's Disconnect and Close buttons until it goes away, and the Add and Edit connector forms
  have no gap between a field and the next label (the generic Add connector form has the same gap).
