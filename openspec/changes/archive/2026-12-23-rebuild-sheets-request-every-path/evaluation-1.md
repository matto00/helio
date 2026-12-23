## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `1ee4826fb0a6755eacfb3f67bd253c5c9d0a5d7b` against live base `8969f98fea5a28c3f74cb8ef3b98adf093f9a74e`
(`resolve-review-base.sh`). Red commit `78112640c` comes before the implementation commit, as required.

### Phase 1: Spec Review — FAIL

Passing:
- AC1 (one derivation): `SheetsRequestDerivation` is now the only caller of `GoogleSheetsSourceConfig.normalize`
  (`git grep` shows one call site, `SheetsRequestDerivation.scala:125`). Create, dry run and apply reach it through
  `validateRestCreate` (`SourceService.scala:151`). The config edit, `inferRest`/`testRest` and analyze-proposal call it too.
- AC2 (every path, red first): `red-backend.txt` has 17 red tests across the edit, infer, test, analyze and null-repository
  paths; the 3 green ones are labelled guards. The red e2e and the red jest runs are committed in `78112640c`.
- AC3 (flag not weakened): on the edit, the flag check runs before `planSheets`, so parameter validation and derivation
  come after it. "flag off + invalid parameters -> 403" proves this. For infer, test and analyze, `derive` checks the flag
  before `normalize`, and the stub receives zero requests.
- AC4: the HEL-2225 and HEL-514 e2e specs (24/24) and the HEL-2216 flag spec pass on my run. HEL-2228's connector-update
  code is untouched, and the full backend suite is green.
- AC5: repair on a `parameters` edit, with `changedKeys` naming `endpoint`, is tested. A tuning-only edit is
  byte-identical (guard). No migration.
- Non-UUID `connectorId` (`SheetsRequestDerivation.scala:116`): **safe**. `connectorId` is `CreateOnly` on the edit, so
  only a stored id reaches it, and create runs `checkConnectorKind` first. The read path's resolver
  (`RestConnectorResolver.scala:28` -> `ConnectorRepository.findByIdOwned:171`) parses the id with the same
  `UUID.fromString`. A string that skips derivation therefore cannot resolve to a connector at read time: the read throws
  just as it did before. Any lenient form `UUID.fromString` accepts parses to the same UUID in both places. Postgres never
  sees the raw string, so the no-hyphen form Postgres would accept is unreachable.

Issues:
1. **Task 2.8 is marked `[x]` but is only partly done (spec divergence from design.md D7 and lane constraint C12).** D7
   requires labelled guards, each shown failable by a recorded mutation, for:
   - (a) plain REST rowCap-only and endpoint-only edits keeping today's `changedKeys` and fetch behaviour;
   - (b) inline-root create and proposal apply storing the derived request.

   Neither exists. The executor's claim that `SourceConfigEditSpec`/`SourceConfigEditReinferSpec` cover (a) is only half
   true:
   - They do pin stored endpoint plus fetch for an endpoint edit (`SourceConfigEditReinferSpec.scala:33-40`) and no fetch
     for a tuning-only edit (`:81-86`), on a connectorId source with a real repository. The harness's `FeatureGate.Closed`
     default means a mutation that sends plain REST through the flag check would turn those tests red with a 403.
   - **No spec anywhere asserts the audit `changedKeys` of a plain REST edit.** `git grep changedKeys -- backend/src/test`
     has one hit, in the new Sheets spec. A mutation of `restPlan`'s `changed` argument, or of the D3 union, as applied to
     plain REST would pass the whole suite.
   - None of the existing specs is labelled a guard, and no mutation run was recorded.

   For (b), only create and dry run are guarded (`SheetsClientConfigDerivationSpec.scala:116-122`); inline-root create and
   proposal apply have no guard.

### Phase 2: Code Review — FAIL

Gates, run fresh in `WORKTREE_PATH` (outputs in `.concertino/scratch/HEL-2227/eval1/`):
- `npm run lint`: 34 errors, all in the gitignored rendered `scripts/concertino/**/*.cjs`. This is the known CON-313
  failure, not this diff. `eslint --max-warnings=0` on every changed `.ts`/`.tsx` file is clean.
- `format:check` 0. `typecheck` 0. `check:scala-quality` clean.
- `npm test`: root 140/140 suites; frontend 1374/1374 suites, 13753 tests, 0 failures.
- `npm --prefix frontend run build` 0.
- Backend: `nice -n 19 sbt -J-Xmx3g` with `HELIO_TEST_JVM_XMX=2g`, `testOnly` in 10 shards, each under the timeout:
  services.sources 68, services.pipelines 136, the other services 202, api.routes.pipelines 126,
  api.routes{sources,googlesheets,proposals,patchsets,assistant} 95, the other api.routes 123, api top-level + http +
  protocols + misc 105, domain.connectors 104, the other domain 199, infrastructure 165. That is 1323 suites, all passed,
  0 failed and 0 aborted. The canceled tests are the opt-in `HELIO_MEASURE` measurements.
- Skipped hooks (CON-185): both commits used `--no-verify`, and both commit messages say so and why (red-by-design jest;
  CON-313 eslint). Disclosed, and my own gate run covers the content.

Issues:
2. **File-length rule (CONTRIBUTING.md:24, "A change that pushes a source file past ~400 lines splits it in the same PR";
   lane Fix-in-PR rule):** `frontend/src/test/renderWithStore.tsx` grows from 391 lines (base) to 405 lines (HEAD), past
   ~400. Every other changed file is under 400 (`PipelineProposalAnalyze.scala` 368, `SourceService.scala` 339).
3. **Mutation evidence does not name its mutations** (C12 "shown failable by a recorded temporary mutation").
   `evidence/mutation-1-tuning-only.txt` through `mutation-4-detection.txt` are raw runner output with no record of what
   was changed in the source. A reader cannot tell from the evidence that the red tests came from the intended mutation,
   rather than from an unrelated break. For example, mutation-2 turns 7 tests red, which looks like the whole derivation
   being bypassed, not just create and dry run.

Checked and fine:
- One seam, order preserved (`derive` replaces `normalizeForConnector` with the same semantics). The fail-closed path
  with no repository gives the curated 400, and a test covers it.
- The derived-key comparison runs on the merged payload, so a `null` or absent value never gives a false 400.
- `changed` and `shaping` follow D3.
- Frontend: Sheets detection uses the connector config, not the brand. The loading state disables Save for REST only.
  The `parameters` patch sends the whole map with the id parsed. Shared `FormField`/`TextField` are used with `aria-*`
  error wiring.

Minor, non-blocking:
- `PipelineProposalAnalyze.scala:325` reaches the derivation through a nullable `sourceService` instead of the non-null
  constructor argument D1 names. It fails closed, but nothing tests that branch.
- The non-UUID branch in `lookup` has no test.

### Phase 3: UI Review — PASS

Setup:
- Servers came up on 7659/10566 with the lane DB exported in the same command. The backend was started through
  `scripts/e2e-backend.sh lane-start`, the C1 exception, so the googleSheets flag is on for the owner tier. A plain
  `start-servers.sh` backend leaves the flag off: Sheets connector create answered 403.
- Servers were stopped with `stop-servers.sh` afterwards; both ports now answer nothing.

Results:
- `e2e/hel2227-sheets-edit-range.spec.ts` passes on my run. It edits Range in the form, and the stored endpoint becomes
  `/spreadsheets/1AbC_def-123/values/'Sheet1'!B2:E20`, read from the lane DB.
- `hel1907-edit-source-settings` (plain REST edit) and `hel2216-feature-flag-sheets-tile` also pass.
- Screenshots in both themes are from my own run (`HEL2227_SHOT=1`), persisted as:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2227/evidence/e2e-evidence/HEL-2227/sheets-edit-light.png`
    (sha256 891edbd6…e875)
  - `/home/matt/Development/helio/.concertino/runs/HEL-2227/evidence/e2e-evidence/HEL-2227/sheets-edit-dark.png`
    (sha256 18d75404…a310)
- What the screenshots show:
  - The Connector row reads "Google Sheets (rest_api)".
  - The Spreadsheet/Tab/Range inputs and the two read limits render, with no endpoint, method, query, headers, body or
    rate-limit controls.
  - The shared form components are themed in both modes, with no layout breakage at 1280.
- Error display (400/403 shown in the error slot), the loading state and the field error have jest coverage, labelled.
  I did not exercise them interactively.
- I did not do the 1100/768/phone resize pass in the MCP browser. The Sheets fields are the same full-width
  `FormField` stack as the REST form, and the HEL-514/2225 phone legs pass. Visual judgement is left to the skeptic.

### Overall: FAIL

### Change Requests
1. Add labelled `GUARD` tests (task 2.8 / D7) for plain REST, on a connectorId source with a real connector repository.
   - A `rowCap`-only edit records audit `changedKeys == Vector("rowCap")` and makes no fetch.
   - An `endpoint`-only edit records `changedKeys == Vector("endpoint")`, stores the new endpoint and fetches once.

   Assert the audit metadata the way `SheetsConfigEditDerivationSpec.scala:63-67` does. Show each guard turning red under
   a recorded temporary mutation, then revert it. Suggested mutation: route plain REST through `planSheets`'s `changed`
   union, or through the flag check.
2. Add labelled `GUARD` tests, each shown failable by a recorded mutation, that:
   - an inline pipeline root create (`POST /api/pipelines` roots or `/roots`, through `PipelineRootWrites`) stores the
     derived Sheets endpoint;
   - a proposal apply (`ProposalResolveOps.resolveRestSource`) stores the derived Sheets endpoint.

   Today only create and dry run are guarded (`SheetsClientConfigDerivationSpec.scala:116-122`).
3. Split `frontend/src/test/renderWithStore.tsx` (405 lines, up from 391) back under ~400 in this PR, without changing
   behaviour. For example, move the preloaded-state slice builders, or the new `connectors` preload, into a sibling
   helper.
4. For every mutation evidence file, the existing four and the new ones from CR1 and CR2, record which source line was
   mutated and how. Put this in a header line written next to the runner output, or in a `mutations.md` index under
   `evidence/`, without retyping runner output.

### Non-blocking Suggestions
- `EditSourceSettings.test.tsx` `open(..., connectorsStatus = "succeeded")` plus `as never`: type the parameter as the
  status union and drop the cast.
- Add a test for `SheetsRequestDerivation.lookup`'s non-UUID branch: infer with a non-UUID `connectorId` behaves exactly
  as before.
- Add a test for analyze-proposal failing closed when `sourceService` is null.
- `SheetsDerivationFixture.scala:9`: a single-name import in braces, `{ConnectorCredentialRepository}`.
