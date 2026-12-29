## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: `79b035f27488f8666ae1d33d29f08b6a35539e6b`, base `6240aa146` (resolved live).

The implementation is sound: every probe of its behaviour passed, on the assembled backend and in the running app. It fails on missing
tests for three rules the design names, one of them a security rule, and on planning text that no longer matches the code.

Evidence is in the run's evidence folder, under `.concertino/scratch/HEL-2275/`: `eval-probe.txt`, `eval-mut2.txt`, `eval-app/sheet-*.png`.

### Phase 1: Spec Review — FAIL

- All acceptance criteria are implemented, and nothing outside the ticket's scope changed. Twitch and Google Sheets specs are unedited; the shared state helper is a pure move.
- C1 to C6 are honoured. The red run failed first (26 backend tests) and was committed before the implementation; each of the 14 mutation logs shows at least one failing test.
- Issue: `design.md` does not record the departures (change request 4).

### Phase 2: Code Review — FAIL

**Gates (records read, not repeated).**

- Lint, frontend, e2e and MCP type checks, format, the check scripts, frontend build and jest (1,445 + 14,250 tests) passed at `145119030`. Only three backend spec files and `changed-files.md` changed after that, so they still hold.
- Backend: 8 shards, final state 0 failed. Shards 2, 3 and 5 each failed once on one pinned field set and passed on the final code. The other five ran before some of those three spec edits, and none of them contains one of the three specs.
- The canceled tests (3, 3, 4, 1, 2, 7, 4, 2 per shard) are all existing opt-in measurements (heap, timing, row samples, real Sleeper file), switched on by an environment variable. None belongs to this change. Normal.
- Spot check: the three sign-in specs and the client-credentials specs in a separate checkout, 151 passed.
- `e2e/hel595-oauth-client-credentials.spec.ts`: 1 passed, 9.5 s (recorded through the gate runner).

**Attack table (D4), each row against its test**

| Row | Test | Result |
| --- | --- | --- |
| Stolen, foreign, expired, reused state | `ConnectorSignInApiSpec`, callback cases | covered |
| Login fixation, both directions | "leave a state alone for another user's browser, and for no session" | covered |
| Two Connectors' providers | "send the code only to the token URL of the Connector its state names" | covered |
| Authorization URL not https | refusals at create, "not start from a stored authorization URL ...", jest for the browser | covered |
| `Host` header | "build the authorization URL ... whatever Host says" | covered |
| Open redirect | exact `Location`; jest for an unknown status | covered |
| Token URL internal | `SignInTokenRequestSpec`; my probe also got `400` at create and at pending create | covered |
| Huge, slow, malformed reply | `SignInTokenRequestSpec` | covered |
| Provider text | fixed statuses, leak spec | covered |

**Agent table (D9)**: all six rows have a test, in `ConnectorSignInReadSpec`, `ConnectorSignInApiSpec` and `connectorSignIn.test.ts`.

**D6**: cases 0 to 5 each have a test with the database state asserted, and request counts on the assembled API. One renewal across two token sources, a waiting read, a stopped lease holder and a late answer are covered.

**What is left in the database**: nothing after disconnect, re-key, delete (at rest, during a renewal, and queued with its store) and user deletion. My probe adds: nothing after a change to `none`, and after a new base URL, token URL, authorization URL or scope. The last two groups have no committed test (change requests 1 and 2).

**Migration test**: it applies every migration, V177 included, as a role created `NOSUPERUSER ... NOBYPASSRLS`, and removes the default privileges first, so V177's own grants are what is tested. Genuine.

**Leak test**: a probe on the same capture at DEBUG shows a bound value of a Slick statement (statement and result loggers), so the capture does include the SQL layer.

**Test rules**: no new browser test, no theme or size loops, the cheapest level throughout. No source file passes 400 lines (largest: `ApiRoutesTree.scala`, 396).

**Edits made outside Write/Edit**: no damage to behaviour. Small traces are in the suggestions.

**Issue behind change request 1.** I replaced `SignInBinding.of` with a hash of the client ID alone, so that a sign-in was no longer tied to the authorization URL, token URL, scope or base URL. All 58 committed tests of the three sign-in specs stayed green. Only my probe failed: after a re-key to another base URL the old grant and tokens stayed.

### Phase 3: UI Review — PASS

Run against the real backend (lane database, `HELIO_API_URL` and `HELIO_APP_URL` set to local addresses, only `.invalid` hosts, navigation to them aborted), light and dark at 1280 and 390 px, plus overflow at 1100 and 768 px:

- Create, a refused parameter with the server's text, create, the edit dialog opening on the sign-in section, start (state, PKCE and redirect address in the URL, stored query kept), the real callback with an unresolvable token URL ("Signing in is unavailable right now"), and the same state again ("not recognised").
- The section when not signed in, signed in, refused, ended and after disconnect (the grant rows for signed in, refused and ended were written by hand, since no provider can answer here); the list chip; the change dialog; the completion page and its text after the secret.
- A signed-out return lands on the login page, and the text still shows after signing in.
- The callback answers `302`, `no-store`, `no-referrer`, a status only. The page address holds no code or state.
- Server without `HELIO_API_URL`: the text names both settings, no fields, Create is off.
- No page error from the app. The only console errors are the browser's own lines for the expected `400` and `503`.

### Overall: FAIL

### Change Requests

1. **Test every part of the binding (D3, D8; "Re-key to another address").** Add tests that turn red when any one of authorization URL, token URL, scope or base-URL origin is left out of `SignInBinding.of`
   (`backend/src/main/scala/com/helio/domain/connectors/SignInBinding.scala:11`). Cheapest: one pure spec that changes one part at a time and expects another value, and the same value for another path on the same origin or another `clientAuth`.
   Also extend "keep the sign-in for a new secret alone, and lose it ..." (`ConnectorSignInApiSpec.scala`) with a re-key to a new base URL that expects no grant and no token row. Save one mutation run with the base URL left out.
2. **Test the change to `none` (D8).** No committed test would fail if `signIns.all(locked.id)` were removed from `ConnectorSignInWrites.patch`: no sign-in spec changes a Connector to `none`. Add a case beside "leave no grant, state or token row when deleted": signed in, one open state, `PATCH` to `authType: "none"`, then no grant, state or token row.
3. **Test the Connectors page itself (D11, task 6.12 "row").** `ConnectorsPage.signInReturn.test.tsx` renders a stand-in component, and no test renders the "Sign in needed" chip or the `signsInHere`/`onCreated` step. So no test covers the hook call in `ConnectorsPage.tsx`, the chip (`ConnectorRow.tsx:98`) or the step that opens the edit dialog.
   Render the real `ConnectorsPage` in jest: at `?signIn=signed_in` it shows the text; a `needs_sign_in` connector shows the chip and a `signed_in` one does not; creating this type opens its edit dialog.
4. **Bring `design.md` in line with the code.** D4: `unavailable` also when the token URL is unavailable. D1: `;` counts as a separator in the reserved-parameter check. D5: a lifetime is capped. The cap in the code is 36,500 days, a hundred years (`SignInTokenReplies.scala`, `MaxLifetime = (3650 * 10).days`), not the ten years reported: settle which one is meant, write it as one plain number and record it.
   Name the class renames and the `scheduled` trigger submit where the design or `tasks.md` describes them.

### Non-blocking Suggestions

- `ApiRoutesServiceWiring.scala:168-174`: the new value was put between the comment about `connectorEntityService` and that value. Move it above the comment.
- A space is missing after a comma in three imports: `AuthorizationCodeTokens.scala:3`, `ConnectorEntityService.scala:4`, `WorkspaceContextService.scala:11`.
- On a server without the setting, "Sign in" on an existing connector says "Could not start the sign-in. Try again." Trying again cannot help. `ConnectorSignInSection.tsx` could show the "not set up" text for the `503`.
- `redirectToProvider` does nothing when the URL is not `https`, so the button seems dead. The server refuses first, so this is only the second line of defence, but a message would be better.
- At 390 px a refused create shows its error below the fold of the form; this type has more fields than the others, so it is easier to miss.
