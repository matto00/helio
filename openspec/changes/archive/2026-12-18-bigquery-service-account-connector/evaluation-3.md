## Evaluation Report — post-merge re-evaluation (evaluation-3.md)

Reviewed HEAD `5183828a72d3263470d3977c09caf736a41c49d9` (PR #1537) against the live base `a7ba9e3e5c4b786e6d56dd9499bad7db9edaab4f` (`resolve-review-base.sh`; still origin/main after a fresh fetch at the end). HEAD did not change during the review.

**Corrections to my earlier reports.** Three of the four change requests below were already present when I passed 778cb5e63. The merge did not cause them; I missed them.
- evaluation-1 said I found no key or token echo in errors, and that every grown file was under 400 lines. Neither statement holds for the access token (CR1) or for `backend/build.sbt` (CR3).
- I also missed the stale `GET /api/connector-brands` contract text (CR2) and the credential-list note promised in design D3 (CR4).

### The merge itself: clean

- `778cb5e63` against `a9b8a1bff` (squash, rebase and archive): outside `openspec/changes`, the only differences are HEL-2185's files from main and our three synced specs. No feature code changed in the squash.
- `git show --remerge-diff 5b1dbd6d9`: exactly three files had conflicts (`ConnectorAuthType.scala`, connectors `README.md`, `ConnectorAuthTypeSpec.scala`), and each resolution keeps both sides. `5183828a7` has an empty remerge diff. This confirms the executor's "three files" claim.
- I compared added and removed lines on both sides (our patch before and after the merge, and main's patch alone and on top of ours). Only those three conflict resolutions differ. Nothing was lost or duplicated from HEL-504 or from us in the 10 files both sides touched.
- V167 is free: origin/main has V165 as its highest migration and no V166 or V167.
- `ApiRoutes`, `ApiRoutesServiceWiring` and `Main` contain only HEL-504's changes. The BigQuery wiring lives in `ApiRoutesPipelineWiring`, which HEL-504 did not touch.
- Spec counts are right for both features. HEL-504 adds no kind and no brand, so eight kinds and eight brands are correct. The `connector-brands` spec makes no claim about `oauth2`.

### Fresh gate runs (evaluator's own, at this HEAD)

| Gate | Result |
| --- | --- |
| Root and frontend jest (3 workers, lane DB) | 136 suites / 1391 tests and 1346 suites / 13487 tests pass |
| Frontend build | pass (`react-router-dom` 7.18.8 is installed) |
| `npm run lint` | exit 1: the 24 known CON-313 errors in `scripts/concertino`, 0 elsewhere |
| format, typecheck, and 20 `check:*` hook steps | all exit 0 |
| Backend: `domain.*`, `infrastructure.persistence.*` | 391 suites / 5810 tests, 0 failed |
| Backend: `services.{sources,googlesheets,workspace,assistant,proposals}`, `api.protocols`, `api.routes.{sources,googlesheets}`, `api.ApiRoutes*` | 196 suites / 2336 tests, 0 failed |
| Backend: `services.{pipelines,patchsets}` | 195 suites / 1503 tests, 0 failed |
| e2e on 5959/8866 (hel527, hel2181, hel2034 desktop and phone, hel1717) | 13/13 pass |

I did not re-run the remaining `api.routes.*` packages (pipelines, dashboards, panels and others), the remaining services packages, or the non-persistence infrastructure packages.

A Sheets source still works in the merged tree: `GoogleSheetsDriverReadSpec`, `GoogleSheetsSourceFlowSpec`, `GoogleSheetsShapeAndGuardSpec`, `GoogleSheetsRedactionSpec` and `GoogleSheetsConnectorRoutesSpec` all ran and passed, as did the BigQuery specs.

**CI on this HEAD is red.** `backend (1)` hit ci-sbt's 840 s deadline. Its log contains no `*** FAILED ***` line and no test summary, so it matches the known deadline fault, but it also means that leg's unfinished tests have no result. `ci-complete` fails as a consequence. The other three backend legs and all e2e legs pass. `workflow-state.md` records that the one allowed rerun was already used on `backend (0)`; whether this counts as a second is the orchestrator's decision.

### Phase 1: Spec Review — FAIL
CR1 breaks a SHALL in the spec. CR2 and CR4 are contract and doc drift.

### Phase 2: Code Review — FAIL
CR1 and CR3.

### Phase 3: UI Review — PASS
The merge changed no BigQuery UI file. The e2e run above covers the tile, the form, the read-mode radio group, refusal of a malformed key, and spacing at desktop and phone sizes. I took no new screenshots and did not use the shared MCP browser.

### Overall: FAIL

### Change Requests

1. **The access token can reach a user-visible error (`BigQueryReader.scala:44-45`).** `openspec/specs/bigquery-connector/spec.md:120` says "Error text SHALL NOT include the key or an access token." HEL-504 added redaction to `RestRequestIssuer`, but it only acts on requests tagged with `RestTokenRedaction.attach`, and only `RestRequestComposer` tags them. BigQuery's requests are untagged, so a non-2xx body passes through unredacted.
   - Reproduced with a probe spec in a throwaway worktree, where the stub's 401 body echoes the token. `fetchInUnit` returned `Left(BigQuery request failed: HTTP 401: {"error":{"code":401,"message":"Invalid token ya29.EVAL-ACCESS-TOKEN-0123456789"}})`.
   - I have no evidence that Google really echoes tokens, so the likelihood is low. The service-account key itself is not exposed this way.
   - The existing test, "turn a BigQuery API error into a curated message without the key", cannot catch this, because its stub body never contains the token.
   - Fix: wrap the request in `send` with `RestTokenRedaction.attach(HttpRequest(...), token)` (same package). Add a red-first test whose error body echoes the token. I have not verified this fix by running it.
   - Probe source and output: `/home/matt/Development/helio/.concertino/scratch/HEL-527/eval/EvalTokenEchoSpec.scala` and `c3-token-echo.txt`.
2. **`.claude/skills/helio-api-contract/SKILL.md:63` (`GET /api/connector-brands`) is wrong in three places:**
   - `authTypes` omits `service_account`.
   - "Seven generic brands ship" should be eight.
   - "`oauth2` is declared but not implemented" is false since HEL-504 (implemented for the `google_sheets` provider only).
3. **`backend/build.sbt` grows from 415 to 419 lines.** CONTRIBUTING.md line 24 and Follow-ups rule 1 say a source file already over 400 lines that a PR grows is split in that PR. The "no file over 400 lines" claim is therefore wrong. Either bring the file back to 415 lines or fewer, or move a block into `backend/project/*.scala`. HEL-837 (#1511) grew this file by 2 lines on 2026-12-16 without a split, so if the owner does not count build files as source files, record that ruling instead.
4. **`connectors/README.md:157-160`:** "A future credentials list route must filter those two names out" covers only the `google-sheets:*` names. design.md D3 says this note extends to the `bigquery:` prefix, and it was never extended. Add `bigquery:<sourceId>` rows to the note.

### Non-blocking Suggestions
- `connectors/README.md:46-48`: the merge left a short, broken line ("only). `oauth2` is implemented for the"). Re-wrap it.
- The PR body's test counts describe commits before the merge; update them after the fix.
- The suggestions in evaluation-2 still stand.

### Process note
The agent guard refused an in-place `sed` edit I attempted in my own throwaway worktree, where I meant to confirm the CR1 fix. I parked that step and did not retry it. The probe worktree has been removed.
