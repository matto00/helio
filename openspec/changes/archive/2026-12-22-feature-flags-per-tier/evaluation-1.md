## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `db00f89567ffe56fdfbec07146b50fb4a184f489` against the live-resolved base `81bce1272faa2d648ce0387bcb8d55b66ef457e1`
(`git diff 81bce1272...HEAD`, 107 files). Inputs: ticket.md, proposal.md, design.md (design gate round 3), tasks.md with Standing
Constraints C1/C2, specs/, files-modified.md, and the driver brief p2216.txt.

### Gate evidence (my own fresh runs, outputs in `.concertino/scratch/HEL-2216/eval1/`)

| Gate | Result |
| --- | --- |
| `npm ci` (frontend) | ok |
| `npm run lint` | exit 1, 24 errors, all in gitignored `scripts/concertino/**/*.cjs` (CON-313, not this diff). `eslint --max-warnings=0` on every changed `.ts/.tsx/.cjs/.js`: clean |
| `npm run format:check` | pass |
| `npm run typecheck`, helio-mcp typecheck, `check:e2e-types`, `check:helio-mcp-types` | pass |
| `npm test` (root 140 suites / 1423 tests incl. `googleSheetsSource.featureOff.test.ts`; frontend 1369 suites / 13725 tests) | pass |
| `npm --prefix frontend run build` | pass |
| Other pre-commit hook steps run by hand (repo-integrity, spec-structure, openspec (+selftest), ci-complete-needs, dependabot, cloud-run-cpu (+selftest), scala-quality, test-temp-dir-hygiene, e2e-evidence-paths, e2e-user-cleanup, e2e-guard-boot-wait, no-credential-leak, eslint-ts-rules, api-url-guard, tokens, e2e-shard selftest) | pass |
| **`npm run check:schemas`** | **FAIL**: `auth/user-features.schema.json: no case class "UserFeatures" found in JsonProtocols.scala or api/protocols/*.scala (add to SKIP set ...)`. This step is in the pre-commit hook AND in CI (`.github/workflows/ci.yml:164`). |
| Backend, `nice -n 19 sbt -J-Xmx3g testOnly` in 7 shards covering every test package (api routes all subpackages + top-level api specs, api.http, api.protocols, services/*, domain/*, infrastructure, spark, testkit, testsupport, app, eval, logging) | 14,237 tests succeeded, 0 failed (shard logs `sbt-shard1..7.txt`; shard 2 was cut by my own `timeout` and re-run as 2b/3–7) |
| e2e (lane backend via `scripts/e2e-backend.sh lane-start` with `HELIO_FEATURE_FLAGS=googleSheets=owner` confirmed in its log; frontend via `start-servers.sh` reusing it; lane DB): `hel2216-feature-flag-sheets-tile`, `hel514-google-sheets-{connector-list,form,return}`, `hel2181-add-source-brand-tiles` | 20 passed, 2 workers, no 429 |
| Migrations in diff | none |

### Phase 1: Spec Review — FAIL

- All ticket Done-when items are implemented: one config object `FeatureFlags` (name, description, `onFor`); tiers free/beta/owner; one-line toggle;
  backend decides and refuses (403 `FEATURE_OFF`); `/me` and every user payload carries `features`; MCP gets the same refusal; Sheets off for
  every tier, tile hidden (server filter + fallback list without Sheets); how-to `docs/feature-flags.md` says which lines to add and to delete a
  flag once live; tests cover off / on for all / owner only. PASS.
- Design decisions D1–D12 are honoured, including the D2a `HELIO_APP_URL` deviation (warning confirmed in the lane backend log), D3 gate built
  inside `GoogleSheetsTokenWiring.build` with a private constructor, D4 refusal order (FEATURE_OFF before SESSION_REQUIRED, verified by
  `FeatureFlagSheetsRoutesSpec`), D11 deploy change in both `cd-backend.yml` and `infra/deploy-backend.sh`. PASS.
- **Task 1.2 is checked but not fully delivered.** It requires, among the route/service cases, "scheduled run and grantee refresh, all built
  through `GoogleSheetsTokenWiring.build`" (design D10 also says "A grantee-refresh case for D3"). No new or changed spec exercises either
  (`git diff --name-only ... backend/src/test | xargs grep -iE "grantee|schedul|runService"` finds only pre-existing Sheets-on runs in
  `GoogleSheetsSourceFlowSpec`). `FeatureFlagSheetsReadSpec` covers driver `inferSchema` with `ConnectorResolveContext.Internal`, refresh and
  preview by the connector owner, which proves the gate but not the two named paths: a pipeline run (the scheduled path, `PipelineRunService`)
  with Sheets off, and a grantee of a different tier refreshing a shared Sheets source (the D3 "owner's tier, whoever is looking" claim at the
  service boundary). See Change Request 3.
- Driver brief items: seam test through the API (backend `FeatureFlagSeamSpec` + frontend `featureFlags.seam.test.tsx` through the axios layer,
  thunk, slice, `useFeature` and the real brand fetch) PASS; through helio-mcp: off case against the pinned fixture body, on via the existing
  success tests, "owner only" left to the backend as design D10 settled. Accepted. Plain-words how-to: present and readable. Deploy-workflow
  change: stated plainly in proposal.md; it must also appear plainly in the PR body (not yet written). Frontend holds no tiers or defaults:
  PASS (it holds flag names only).
- Workflow CONSTRAINTS C1/C2: C1 judged below (disclosed expectation changes). C2: `FeatureGate` is the one helper every route and service uses;
  see non-blocking note on the duplicated lookup lambda in `Main.scala:235` vs `ApiRoutesCoreWiring.scala` (`featureGate`).
- Disclosed expectation changes, judged:
  - `UserPreferencesCanvasRoutesSpec` now strips `features` from the normalised `/me` before comparing with its committed canvas fixture. Same
    treatment as the existing `emailVerification` strip, the fixture and canvas assertions are unchanged, and `features` has its own byte-exact
    seam (`FeatureFlagSeamSpec`). Accepted as set-up.
  - `AddSourceModal.brands.test.tsx` fallback 9 -> 8 tiles: the direct consequence of task 3.2 / design D7 (Sheets out of the fallback list), not a
    weakened assertion. Accepted.
  - D7a placed in `ConnectorSelectField.tsx:96-103` rather than `brandOfConnector`: `brandOfConnector` has exactly one consumer
    (`ConnectorSelectField`), the generic REST brand's `authTypes` lack `oauth2`, so the effect is the decided one (a stored Sheets connector is
    offered under no tile) and the jest case proves it. Accepted.

### Phase 2: Code Review — FAIL

- **Mechanical gate failure (blocking, CI-visible).** `npm run check:schemas` fails on the new `schemas/auth/user-features.schema.json`
  (title `UserFeatures`, no matching case class; `features` is a `Map[String, Boolean]` on `UserResponse`). Design D7 assumed the drift check
  would not pair a Map-typed schema; it does pair by schema title. CI runs this at `.github/workflows/ci.yml:164`, so the PR would fail.
- **Skipped hooks (CON-185).** Every commit used `git commit -n`, disclosed under CON-313 ("root eslint fails only in rendered scripts"). The
  brief's CON-313 procedure requires running every OTHER hook step by hand before `-n`; `check:schemas` is one of them and fails on this diff,
  so the disclosure was incomplete: the bypass hid a real gate failure beyond CON-313.
- **CONTRIBUTING "Imports & Qualifiers" [mechanical].** `backend/src/test/scala/com/helio/api/routes/googlesheets/FeatureFlagSheetsRoutesSpec.scala:181`
  inlines `java.nio.file.Files.readString(java.nio.file.Paths.get(...))`. The sibling `FeatureFlagSeamSpec` imports `java.nio.file.{Files, Paths}`
  correctly. (`check:scala-quality` passes, so it evidently does not scan this case; the rule still binds.)
- **Readability.** `frontend/src/features/featureFlags/useFeature.ts:3-5`: two JSDoc blocks are stacked above `useFeatureAnswers`; the first
  ("whether the backend turned the named feature on ... a key the backend did not send is OFF") documents `useFeature`, which is left with no
  doc comment. A misattached doc comment on the one hook the how-to tells future flag authors to use.
- DRY / modular / type safety / error handling: resolver is pure and small; `FeatureGate` fails closed on lookup failure or missing user
  (tested); refusal rendered through the existing `AuthRefused` path with a new `FeatureOff` kind; no untyped escape hatches. Security: no secret
  values logged (readiness warnings name settings only). PASS apart from the notes below.
- Tests meaningful: the resolver, wiring warning, payload consistency (register/login/MFA/beta vs `/me` with a non-default resolver), seam,
  routes and read gate are real, DB-backed and mutation-sensitive. Gap: Change Request 3.
- File length (~400 limit, created or grown files): largest grown source files `AddSourceModal.tsx` 399 -> 400 (at, not past, the limit),
  `ApiRoutesTree.scala` 386 (unchanged count), `Main.scala` 373 -> 379, `SourceService.scala` 340 -> 352; every new file is under 280
  (`FeatureFlagSheetsReadSpec.scala` 276). `CONTRIBUTING.md` 410 -> 415 is a doc, not a source file. PASS.
- No dead code, no TODO/FIXME, no migration.

### Phase 3: UI Review — PASS

Servers: lane backend through `scripts/e2e-backend.sh lane-start` (the brief's C1 exception, lane DB, `ANTHROPIC_API_KEY` empty, override
confirmed in its log: `HELIO_FEATURE_FLAGS: flag 'googleSheets' is on for owner` plus the D2a `HELIO_APP_URL` warning), frontend through
`start-servers.sh` (reused the healthy backend), `assert-phase.sh servers` PASS; both stopped with `stop-servers.sh` afterwards.

- Happy path (owner tier, flag on): hel514 round trip, form, connector-list and hel2216 owner-after-reload specs pass in a real browser.
- Off path, checked by hand in the shared browser on port 7648 as a fresh free user: register answers `features: {googleSheets: false}`;
  `/home?googleSheets=connected` is cleared to `/home` with no toast (stale return ignored); Add source shows 8 tiles, no Google Sheets;
  `POST /api/google-sheets/oauth/start` -> 403 `{"code":"FEATURE_OFF","message":"Google Sheets is not available for your account"}`;
  `GET /api/google-sheets/oauth` -> 403; `DELETE /api/google-sheets/oauth` -> 204; `/api/connector-brands` lacks `google_sheets`.
- Console: no app errors (only the expected 401 before sign-in and the 403s from my own probe fetches).
- Breakpoints: picker at 1440 / 768 / 375: no horizontal overflow once settled, all 8 tiles inside the viewport at 375; hel2181's 390 px spec passes.
- The residue user I created (`ec702c41-5fb9-40e0-adc0-27f4ef5b70d4`) was deleted from `helio_hel2216` with `buildUserDeleteSql` by exact id.

### Overall: FAIL

### Change Requests

1. **Fix the CI-failing schema drift check.** In `scripts/check-schema-drift/case-classes.mjs`, add `"UserFeatures"` to the `SKIP` set with a
   comment in the file's style, e.g. `"UserFeatures", // HEL-2216: UserResponse.features is a Map[String, Boolean] (one key per flag), no case
   class; FeatureFlagSeamSpec validates the real /me features against this schema`. Then run `npm run check:schemas` and
   `npm run check:schemas:selftest` and confirm both pass. Correct design.md D7's sentence "so `check-schema-drift` does not pair it with a
   case class" to say it is listed in the drift check's SKIP set.
2. **Inline FQN:** `backend/src/test/scala/com/helio/api/routes/googlesheets/FeatureFlagSheetsRoutesSpec.scala:181` — add
   `import java.nio.file.{Files, Paths}` at the top and use `Files.readString(Paths.get(...))`.
3. **Deliver task 1.2's two missing cases** (or uncheck the task and explain to the orchestrator): (a) a pipeline run over an existing Sheets
   source (`PipelineRunService.submit`, the scheduled-run path) with Sheets off for the connector owner fails with "Google Sheets is turned off for
   this account. The source and its data are kept.", makes no Google or token-provider call, and leaves the stored data intact; (b) a grantee
   case: a Sheets source owned by a user whose tier has the flag on, shared to a user whose tier has it off, refreshes for the grantee (and the
   reverse is refused), with the driver built through `GoogleSheetsTokenWiring.build`. Both fit in `FeatureFlagSheetsReadSpec` (276 lines) only if
   it stays under ~400; otherwise put them in a new spec file.
4. **`frontend/src/features/featureFlags/useFeature.ts:3-5`:** move the first JSDoc block (the "whether the backend turned the named feature on
   ..." text) down to sit directly above `export function useFeature`, so each export carries its own comment.
5. **Re-run every pre-commit hook step** other than the root eslint step (CON-313) before the next commit, and name in the PR body which hook step
   failed and why `-n` was still used. The `-n` disclosure for cycle 1 must also mention that `check:schemas` was failing.

### Non-blocking Suggestions

- `FeatureFlagSheetsRoutesSpec.scala:161` test name says "then refuse a free user's source create on it", but the body only asserts the owner
  (sessionB) being refused on `offRoutes`. Rename it, or add the free-user assertion.
- C2: the tier lookup `id => userRepo.findById(id).map(_.map(_.tier))` is written twice (`Main.scala:235` for the token wiring and
  `ApiRoutesCoreWiring.featureGate`). A `FeatureGate.tierLookup(userRepo)` (or similar) factory would make the one shared lookup literal.
- `ConnectorEntityService.update` now reads the connector twice (`findByIdOwned` for the flag check, then again in `updateChecked`); passing
  the found row through would save a query.
- `useFeatureGatedBrands` + `BRAND_FORMS[...].feature` add a client-side check on top of the server's brand filter. It is a boolean check, not a
  rule, so it meets the ticket, but `docs/feature-flags.md` "Add a flag" step 4 should mention that a brand-tied flag also needs the
  `feature` key on its `BRAND_FORMS` entry, or the next flag author will miss it.
- `AddSourceModal.tsx` sits at exactly 400 lines; the next change to it will need a split.
- PR body: list the `cd-backend.yml` / `infra/deploy-backend.sh` `GOOGLE_SHEETS_REDIRECT_URI` addition plainly as a production-visible change
  (brief requirement), and the specs moved to a Sheets-on resolver as set-up (D2b).

### Follow-ups for triage

None found that need a ticket.
