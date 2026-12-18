## Evaluation Report — Cycle 2 (evaluation-2.md)

I reviewed HEAD `f2fdba6e13942a994d5f856173d9f453384a500f`, which adds commit f2fdba6e1 on top of a01c97143, the commit evaluation-1.md reviewed. I resolved the base live as `1a3b2c4459c97b7194f62723ac355a70f4694ac4`. The worktree was clean.

The delta since cycle 1 is:
- 1 main-source line, a whitespace fix in `ConnectorAuthShape.scala`.
- 3 test files.
- SKILL.md, spec.md and tasks.md.
- Two new committed files: `evidence/mutation-6.1.txt` and `evaluation-1.md`.

No frontend or schema file changed.

### Change requests from evaluation-1.md, checked one by one

1. **Inline FQN: fixed.** Both specs now import `java.net.InetAddress` at the top and use the bare name (`GoogleSheetsDriverReadSpec.scala:92`, `GoogleSheetsSourceFlowSpec.scala:113`). A `git grep` finds no remaining non-import `java.net.` in the Google Sheets specs.
2. **Route names: fixed.**
   - In SKILL.md:70, `PUT /api/connectors/:id/credential` and `POST /api/sources` now match the routes I checked live in cycle 1.
   - spec.md:62 now reads `POST /api/sources`.
   - `PATCH /api/data-sources/:id` at spec.md:68 is unchanged, which is correct.
3. **authType-change refusal test: fixed.** `GoogleSheetsConnectorRoutesSpec` now has "refuse a patch that changes the authType away from oauth2, and write nothing".
   - It PATCHes `none` and `bearer`, expects `400` with "cannot change its authType", and then a GET still shows `oauth2` and `google_sheets`.
   - In `evidence/mutation-6.1.txt`, exactly this test fails (12 passed, 1 failed).
   - The `leavesOAuth` branch is back at HEAD (`ConnectorEntityService.scala:130,139`).
4. **tasks.md 5.6 and spacing: fixed.**
   - Task 5.6 now says the create tests are service-level, through `SourceService.createRest`, and points to the live route evidence.
   - `ConnectorAuthShape.scala:65` now reads `defaultHeaders  = readDefaultHeaders(...)`.

Skipped hooks (CON-185): the f2fdba6e1 commit message says `-n` and gives the CON-313 reason. My lint run below confirms that reason.

### Gates (run fresh at f2fdba6e1)

| Gate | Result |
| --- | --- |
| `npm run lint` | exit 1. All 24 errors are in the gitignored rendered `scripts/concertino/**/*.cjs` (CON-313), with 0 outside it. Same as cycle 1. |
| `npm run format:check`, check:scala-quality, check:openspec, check:spec-structure, check:no-credential-leak | all exit 0 |
| `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.* com.helio.api.routes.sources.*"` | 274 suites (251 + 23), 4911 tests, 0 failed, 4 min 1 s |
| `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.services.sources.* com.helio.api.protocols.*"` | 84 suites (51 + 33), 868 tests, 0 failed, 2 min 23 s |

Why this scope is enough:
- These two runs cover every changed spec file, plus every domain suite, because a domain file changed.
- The only main-source change is one space inside an argument list. It changes no bytecode behaviour, so the full 1223-suite run from cycle 1 still holds for the other packages.
- No frontend file changed, so I did not repeat jest or the build.

Raw outputs are in `/home/matt/Development/helio/.concertino/scratch/HEL-504/eval2-*.txt`.

### Phase 1: Spec Review — PASS

The artifacts now match the implementation: spec.md uses the right create route, task 5.6 has the corrected wording, and SKILL.md is correct. No scope change since cycle 1. `workflow-state.md` CONSTRAINTS is `[]`.

### Phase 2: Code Review — PASS

All three cycle-1 code issues are resolved. The new test would catch a real regression, as mutation 6.1 shows. Cycle 2 adds no new code paths.

### Phase 3: UI Review — PASS

No UI-affecting file changed since cycle 1. The frontend, schemas and routes are byte-identical to a01c97143. The live UI and route checks in evaluation-1.md therefore still describe this HEAD:
- The connector is labelled "Google Sheets".
- The Edit modal shows the hint and offers no credential rotation.
- Rename keeps the provider.
- There were no console errors, and nothing breaks at 768 or 390 px.
- `POST /api/sources` returns the create envelope (evidence: `/home/matt/Development/helio/.concertino/runs/HEL-504/evidence/.concertino/scratch/HEL-504/eval1-live-create.txt`, `.../eval1-live-badparam.txt`).

### Overall: PASS

### Non-blocking Suggestions (carried from cycle 1, unchanged)

- The D6 wiring spec does not exercise `Main` itself (Main.scala:219-240). A small factory would make the sharing of one token provider testable.
- A `bearer` connector PATCHed to `oauth2` keeps an unused credential row.
- The masked `••••••••` credential placeholder for an `oauth2` connector is a visual call for the skeptic.
