## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed `c0c88a351ea43ac701bead50e4abc391541b56c3` against base `a7ba9e3e5c4b786e6d56dd9499bad7db9edaab4f` (resolved live).
Task 0.3 (merge of HEL-527, PR #1537, still OPEN) was not judged, as briefed.

### Phase 1: Spec Review — FAIL

- **Acceptance criterion 1 is not met.** "Connect Google Sheets" cannot reach Google against the real backend (CR1).
- **Two spec scenarios do not hold after a return.** "the form ... SHALL NOT offer Create again" and "Saved values SHALL be used once" both fail (CR2).
- **`InlineConnectorSetup` does less than the spec delta and README say** (CR4).
- Verified and fine:
  - `config.brand`: storage, validation, PATCH carry-over and read-back of old rows.
  - The `/home` callback target, the deploy flag and its API origin (`docs/deployment.md`), the env-vars and api-contract rows.
  - Leftovers (a) to (d) and the generic-icon decision, as recorded.
  - No Flyway migration. `RestRowShape.scala` is untouched. Neither the UI nor the MCP tool matches on `fetchError` wording.
  - `workflow-state.md` holds no constraints.
- Tasks 0.3 and 2.4 are unticked. 0.3 is expected. 2.4 is moot because no logo ships; tick it or mark it not applicable.

### Phase 2: Code Review — FAIL

Gates I ran myself in the worktree:

| Gate | Result |
| --- | --- |
| Root `npm run lint` | Exit 1: 24 errors, all in the gitignored rendered `scripts/concertino/` files (CON-313). None in a tracked file. |
| `npm run format:check`, frontend `typecheck`, frontend `build` | Pass |
| Root `npm test` | Pass: 137 suites / 1412 tests, then 1360 suites / 13620 tests |
| Backend, affected packages | Pass: 104 suites, 1482 passed, 0 failed, 3 canceled |
| `e2e/hel514-*` and `e2e/hel2181-*` | Pass: 9 of 9 (but see CR1: they stub the wrong start response) |
| `openspec validate --strict` | Valid |

The backend run covered the connectors, sources-connector and Google Sheets packages plus `CredentialSurfaceEnumerationSpec`. I did not run
the whole `sbt testFull`. It is owed on the final tree, after the HEL-527 merge.

**Credential allow-list: justified for all three files.**
- `helioApi/googleSheets.ts`: the only value is a literal `credential: ""`, and responses are mapped by field.
- `tools/googleSheetsSource.ts`: description and comment prose only.
- `tools/googleSheetsSource.test.ts`: assertions with planted sentinels.
- The title change (nineteen to twenty-two) matches the map. The spec was not weakened: it still compares exact sets.

**Saved return record (task 5.3b): sound.**
- The sign-out hook is registered from `store.ts`, so it exists after the full page load back from Google.
- `takeReturnRecord` deletes and ignores another user's record or one with no user id, and keeps the record while auth is loading.
- `sources.addSourceReopen` is reset on `clearAuth` by the root reducer.
- Login, register and the Google callback all run `discardEarlierSession(clearAuth())` before the new user is set, so an in-app account switch clears it too.
- A cookie swap without a sign-out is covered by the user id. The e2e ownership test passes.

Other issues: CR1, CR2, CR4, CR5.

### Phase 3: UI Review — FAIL

I drove the running app on port 5946 with my own Chromium, not the shared MCP browser. I covered both themes at 1440x900 and 390x844: no
grant, the real 503, returned and unread. In one theme per width I covered created, first use with no connector, connector creation and the
create-pipeline host. Add root ran on desktop only; my selector found no add-root button on the phone. Refused consent and a failed status read
ran on the phone, Reconnect from the unread state on desktop.

- With the real start response the browser goes to `/undefined` (CR1).
- After a return, a second identical source can be created (CR2).
- **"Google Sheets is connected." beside the server's "not connected" text is not acceptable** (CR3).
- The selected-connector note is false for a Sheets connector (CR3).
- Working:
  - The 503 state is curated, and refused consent restores the form with a curated message.
  - Reconnect from the unread state opens no form and names the source.
  - The nested return shows the "return to your pipeline" line in both hosts.
- No sideways overflow at 1440, 1100, 768 or 320. The only console error is the browser's own line for the expected 503.
- I did not open the Edit connector modal in the browser. Its masked-placeholder fix is confirmed by code and unit test only.

Evidence:
- `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval1/ui-findings.txt`
- `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval1/seam-real-shape.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval1/desktop-dark-4-unread.png`

### Overall: FAIL

### Change Requests

1. **Blocking: Connect sends the user to `/undefined`.** `googleSheetsGrantService.ts` reads `response.data.url`, but
   `POST /api/google-sheets/oauth/start` answers `{authorizationUrl}` (`GoogleSheetsOAuthRoutes.scala:46`, `AuthProtocol.scala:75`,
   api-contract, `GoogleSheetsGrantFixture.scala:275`). With the start call stubbed to that real shape, the browser landed on
   `http://localhost:5946/undefined`. Every test hides this because each one stubs `{url}`, copied from design.md.
   - Read `authorizationUrl`. Treat a missing, non-string or non-`https://accounts.google.com/` value as a failed start, as
     `startGoogleSignIn` does (`authService.ts:85-92`), so the curated message shows and nothing navigates.
   - Commit the red run first: a service test with the real shape, plus one for a malformed answer.
   - Tie the test to the contract (`schemas/auth/google-oauth-start-response.schema.json` or a shared fixture the backend spec also reads), so
     the two sides cannot drift again.
   - In `e2e/hel514-google-sheets-source.spec.ts`, answer start with `{authorizationUrl: "https://accounts.google.com/..."}` and route that Google
     URL to redirect to `/home?googleSheets=connected`. Fix the ownership test's `{url: "about:blank"}` stub as well.
   - Correct `{url}` in design.md (Context, D6, D7).

2. **Blocking: a restored form can create the same source twice.** `AddSourceModal.tsx` passes `initial={reopened?.values ?? null}` on every
   mount of the brand form. Return from Google, Create, get a `fetchError`, click another tile, then click Google Sheets: the form is back with
   all values and Create enabled. A second click made two sources of the same name in all four theme and width combinations. The code comment and
   design D6 both say that switching tiles and back shows an empty form.
   - Apply the restored values to the first mount only.
   - Add a red-first test for return, tile switch, tile back (fields empty), and one for the same path after a `fetchError`.

3. **Contradictory and false text in the form.**
   - **Unread state** (`GoogleSheetsGrantPanel.tsx`): "Google Sheets is not connected: connect your Google account, then try again" is followed by
     "Google Sheets is connected." A revoked grant, which still reads `connected: true`, would pair "access was revoked" with the same line. When
     `showReconnect` is set, drop the "is connected" sentence and keep the buttons. Do not match on the `fetchError` text.
   - **Selected-connector note** (`ConnectorSelectField.tsx`): "its saved credential is applied automatically" is untrue for a connector that
     stores none. For a brand with an `oauthProvider`, say it reads with the user's connected account. Branch on the brand field, not on an id.
   - Add a test for each.

4. **`InlineConnectorSetup` does not match the spec delta or the README.** Both say it pre-fills `defaultBaseUrl`, limits the auth types to the
   brand's and writes `config.oauthProvider`. It only uses `brand.kind` and `config.brand`, so an OAuth brand passed to it would be refused with
   `400`. No caller does that today. Either implement those three behaviours with a test, or narrow the `connector-brands` delta and
   `domain/connectors/README.md` to what it does.

5. **Small code fixes.**
   - `RestApiForm.tsx`: `const REST_API_BRAND` sits between import statements. Move it below the imports (CONTRIBUTING.md, "Imports & Qualifiers").
   - `AddSourceReopen.notice` is stored and never read. Remove it from the type and from `useOAuthReturn`.
   - `ConnectorSelectField.tsx`: drop the `activeBrand` alias of `brand`, and rename `restConnectors`, which now holds any brand's connectors.

### Non-blocking Suggestions

- The index holds uncommitted deletions of `evidence/gate-backend-passA.txt` and `evidence/green-4.txt`. Commit or restore them before the next gate.
- Root lint fails on the rendered files, so the pre-commit hook does too. No commit message mentions a skipped hook. If any commit used `-n`,
  say so in the PR body.
- `CreateConnectorModal` shows "e.g. Stripe" as the name placeholder for the Google Sheets brand.
- "Name is required." renders below the Create button, off screen on a phone. The field itself is focused and outlined.
- In the unread state the Source name field is still editable but does nothing.
- For the skeptic: "(rest_api)" shows in the Sheets connector picker, and the form's footer scrolls with the content.
