## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `a01c9714306de2e674d436c2e9eb95ade2ed699f` (commits 8d39ec6d8 red run, a01c97143 implementation) against base
`1a3b2c4459c97b7194f62723ac355a70f4694ac4` (resolved live with resolve-review-base.sh). Worktree clean at review time.

### Gates (run fresh by the evaluator, not taken from the executor)

| Gate | Result |
| --- | --- |
| `npm run lint` | exit 1: 24 errors, every one in the gitignored rendered `scripts/concertino/**/*.cjs` (agent-guard, follow-up-policy, lib/*). These are the known CON-313 errors. No error in any file this diff touches. |
| `npm run format:check` | pass |
| `npm run typecheck` | pass |
| `npm test` (root + frontend, 3 workers, lane DATABASE_URL) | 135/135 suites, 1384 tests; 1341/1341 suites, 13457 tests |
| `npm --prefix frontend run build` | pass |
| check:scala-quality, check:schemas, check:openspec, check:jest-shards, check:spec-structure, check:no-credential-leak, check:test-temp-dir-hygiene, check:repo-integrity, check:migration-versions | all exit 0 |
| Backend, `nice -n 19 sbt -J-Xmx3g "testOnly ..."` in 8 shards, each under 7 min | domain 251 suites / 4620 tests; services+small pkgs 202 / 1609; services 143 / 1684; services rest + infrastructure 224 / 1938; api.routes.pipelines 116 / 1173; api.routes dashboards/auth/panels/sources 117 / 1107; api.routes rest 86 / 656; api top-level/http/protocols 84 / 966. **1223 suites, 0 failed, 0 aborted.** The suite counts match the full test tree (api 403, domain 251, services 392, infrastructure 162, small packages 15). |

Raw outputs: `/home/matt/Development/helio/.concertino/scratch/HEL-504/eval1-*.txt`.

Red run and mutations checked: `evidence/red-run.txt` shows 4 suites completed, 14 passed, 54 failed, no compile error (the failures are assertion or `None.get` on a `Left`). Mutations 5.1, 5.2, 5.3, 5.4, 5.5a, 5.5b, 5.7 and 5.8 each show named failing tests that match their target. The 5.3 deviation (a fixed non-owner id rather than "the caller") is acceptable. `GoogleSheetsDriverReadSpec` asserts `tokenCalls == (OwnerA, ...)` for an `Owned(CallerB)` read, so a caller mutation would also go red.

Skipped hooks (CON-185): both commits say `-n` and give the CON-313 reason in their messages. My own lint run confirms the only failures are in the rendered scripts.

### Phase 1: Spec Review — PASS (with artifact fixes in CR 2 and CR 4)

- Every acceptance criterion is covered. Create reads the range and stores `inferred_schema`. CR4 restated this at planning, and the ticket's stale DataType companion is documented in proposal.md. The owner's token is used and refreshed within 60 s. A missing grant gives the fetch-error envelope. The scope is `.readonly` only and every request is a GET. No token appears in any response. The Sheets API is mocked. The change is additive, and `DataSourceKind` is unchanged.
- Following the README instead of the ticket's new kind (D1) and adding no brand entry (D2) are stated deviations, approved at the design gate. There are no ConnectorBrandRegistry, logo or tile changes in the diff.
- Brief items confirmed by the evaluator:
  - Run path: `fetchInUnit` passes `config.rowShape` (RestApiConnectorDriver.scala:278), and `GoogleSheetsSourceFlowSpec` runs a real pipeline through `PipelineRunService.submit`.
  - Missing grant, live on the lane backend: `POST /api/sources` returned 201 with `fetchError: "Google Sheets is not connected: ..."` and the source saved. `/api/sources/:id/preview` and `/refresh` returned 502 with the curated text, not a 500.
  - The README is corrected.
  - `RestApiConnectorDriver.scala` is 396 lines (392 at base). No touched file passes ~400 lines.
- Scope: no creep. The frontend change is limited to the label, hint and no-rotation behaviour named in task 4.2.
- `workflow-state.md` CONSTRAINTS is `[]`, so no binding entries apply.
- Planning-artifact accuracy: see CR 2 (spec.md and SKILL.md name the wrong create route) and CR 4 (task 5.6 text does not match the test).

### Phase 2: Code Review — FAIL

Issues:

1. **Inline FQN, against the CONTRIBUTING.md "Imports & Qualifiers" rule.** `check:scala-quality` does not catch it because `java.net.` is not in its prefix list. The rule is binding regardless.
   - `backend/src/test/scala/com/helio/domain/connectors/GoogleSheetsDriverReadSpec.scala:91`: `(host: String, addr: java.net.InetAddress)`
   - `backend/src/test/scala/com/helio/services/sources/GoogleSheetsSourceFlowSpec.scala:112`: same.
2. **Untested refusal branch.** The authType-change refusal (`ConnectorEntityService.scala:130` `leavesOAuth`, `:139` "An oauth2 connector cannot change its authType") is documented in SKILL.md and works live: PATCH `{"config":{"authType":"none"}}` returned 400. No spec exercises it, though. Both PATCH cases in `GoogleSheetsConnectorRoutesSpec` ("refuse a replacement config that drops or changes the provider") keep `authType: "oauth2"`, so they fail on the provider rule instead. Deleting the `leavesOAuth` branch would leave every test green.
3. **Formatting typo:** `ConnectorAuthShape.scala:65` reads `defaultHeaders  =readDefaultHeaders(...)`, with the space missing after `=`.

Everything else is sound:
- The guard runs before the token is read and again in `composeRequest`.
- `joinUrl` cannot change the host, because the pinned base carries the `/v4` path. A source PATCH can only change the path or query on sheets.googleapis.com, with GET only and a read-only scope.
- Redaction runs before the cap and handles a partial tail. Non-oauth2 error text is byte-identical, as the bearer case asserts.
- The token-source adapter logs only the error class.
- `rowShape` is threaded through every `RestApiConfig(` construction site (SourceConfigPayloads, the bare-url rebuild at SourceService:162). It survived a rowCap-only PATCH live on the lane backend.
- Types are sound and there is no dead code.

### Phase 3: UI Review — PASS

Lane servers ran on 5936/8843 against `helio_hel504`. The test user was confirmed in the lane DB.
- `/connectors` lists the connector with Credential "Google Sheets", and there were no console errors.
- Test connection shows the curated "Google Sheets is not connected ..." text inline.
- The Edit modal shows the hint "This connector reads with your connected Google account; it holds no credential." There is no Replace credential button.
- Rename-and-save works, with the toast "Connector "Budget sheet 2" updated.", and `oauthProvider` survived on a later GET.
- At 768 and 390 px there is no horizontal overflow and the label is still visible.
- The servers were stopped afterwards with stop-servers.sh.

Route-level evidence: this closes the 5.6 gap the executor flagged. The live `POST /api/sources` envelope and the 400 for a bad parameter are saved at:
- `/home/matt/Development/helio/.concertino/runs/HEL-504/evidence/.concertino/scratch/HEL-504/eval1-live-create.txt`
- `/home/matt/Development/helio/.concertino/runs/HEL-504/evidence/.concertino/scratch/HEL-504/eval1-live-badparam.txt`

`SourceRoutes.scala:61-64` is a thin pass-through to `createRest`, so the service-level specs plus these live calls prove both create scenarios.

### Overall: FAIL

### Change Requests

1. Import `java.net.InetAddress` at the top of `GoogleSheetsDriverReadSpec.scala` and `GoogleSheetsSourceFlowSpec.scala`, and use the bare `InetAddress` at :91 and :112 respectively.
2. Fix the route names in the contract docs.
   - In `.claude/skills/helio-api-contract/SKILL.md:70`, change `POST /api/connectors/:id/credential` to `PUT /api/connectors/:id/credential`. The route is `put` at `ConnectorEntityRoutes.scala:92-93`, and the spec itself uses `Put`.
   - In the same line, change `POST /api/data-sources` to `POST /api/sources`. Live, `POST /api/data-sources` is the dataset create and answers 400 "A required field is missing. (field: columns)". The REST create is `SourceRoutes` `pathPrefix("sources")`.
   - Make the same `POST /api/sources` fix in `specs/google-sheets-source/spec.md:62`. Leave `PATCH /api/data-sources/:id` at :68 as it is: that path is correct.
3. Add a test to `GoogleSheetsConnectorRoutesSpec` that PATCHes a Sheets connector with `{"config":{"authType":"none"}}` (and/or `bearer`). It should expect `400` with a message that includes "cannot change its authType", and a later GET should still return `authType: "oauth2"`. Record the mutation: remove `else if (leavesOAuth)` and check the test goes red.
4. Fix `tasks.md:45` (5.6) so it says what was built: "Create through `SourceService.createRest` (the route at SourceRoutes.scala is a pass-through) against a local stub Sheets server ...". Also fix the spacing at `ConnectorAuthShape.scala:65`.

### Non-blocking Suggestions

- The D6 wiring spec proves that `ApiRoutes` uses a provider passed in through `GoogleSheetsSettings.tokenProvider`. It does not prove that `Main` passes the same instance it gives the driver (Main.scala:219-240), because `Main` is not under test. Consider extracting the two lines into a small factory that a test can call.
- A `bearer` connector PATCHed to `oauth2` keeps its stored credential row unused (`hasCredential = false` is passed on update). This is harmless, but worth a sentence in SKILL.md or a follow-up.
- The Edit modal still shows the masked `••••••••` credential placeholder for an `oauth2` connector, which holds no credential. This is existing behaviour shared with `none`. Leave the visual call to the skeptic.
