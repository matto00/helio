## Evaluation Report — Cycle 3 (evaluation-3.md)

A full evaluation of HEAD `2960fcd7dcbccb8eaedada5f25acf2394a7d2a5b`, as the orchestrator asked. HEAD is the merge of origin/main (`a7a4c4c5d`) into
the branch. On top of cycle 2 it carries `f6f8c47ec` (red guard, evaluation reports committed) and `aac387cdc` (the fix). The live-resolved base is now
`a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6`. The merge brings only main's `.gitignore` / `.cursor/` change; `git diff a7a4c4c5d HEAD -- .cursor
.gitignore` is empty, so it adds nothing of its own. Earlier reports: `evaluation-1.md`, `evaluation-2.md`.

### Gate evidence (all fresh, this cycle, outputs in `.concertino/scratch/HEL-2216/eval3/`)

| Gate | Result |
| --- | --- |
| `cd frontend && npm ci` | ok |
| `npm run lint` | exit 1, 24 errors, every one in gitignored `scripts/concertino/**/*.cjs` (CON-313); 0 files outside it |
| Every other pre-commit hook step, by hand (repo-integrity, typecheck, e2e-types, helio-mcp-types, format:check, check:schemas + selftest, spec-structure, openspec + selftest, ci-complete-needs, dependabot + selftest, cloud-run-cpu + selftest, scala-quality, test-temp-dir-hygiene + selftest, e2e-evidence-paths + selftest, e2e-user-cleanup + selftest + core selftest, e2e-guard-boot-wait + selftest, prune-orphan-conversations selftest, no-credential-leak + selftest, eslint-ts-rules + selftest, api-url-guard + selftest, tokens + selftest, e2e-shard selftest) | all pass |
| `npm test` (root jest 140 suites / 1423 tests; frontend 1369 suites / 13725 tests) | pass |
| `npm --prefix frontend run build` | pass |
| Backend, full suite in 6 `nice -n 19 sbt -J-Xmx3g testOnly` shards covering every test package (all 21 `api.routes` subpackages + top-level api and routes specs, `api.http`, `api.protocols`, every `services.*`, every `domain.*`, `app`, infrastructure, spark, eval, logging, testkit, testsupport) | **14,241 succeeded, 0 failed** (`sbt-1..6.txt`; the 4 more than cycle 1 are `FeatureFlagSheetsRunSpec`) |
| e2e against the `scripts/e2e-backend.sh lane-start` backend (lane DB, `ANTHROPIC_API_KEY` empty, log confirms `HELIO_FEATURE_FLAGS: flag 'googleSheets' is on for owner` + the D2a `HELIO_APP_URL` warning), frontend via `start-servers.sh` reusing it: `hel2216-feature-flag-sheets-tile`, `hel514-google-sheets-{connector-list,form,return}`, `hel2181-add-source-brand-tiles` | 20 passed, 2 workers, no 429, 21 throwaway users deleted by the global teardown |
| Migrations in the diff | none |

### Cycle 2 change requests

1. **The run reports the turned-off message.** `FeatureFlags.GoogleSheetsOffMessage` (`domain/features/FeatureFlags.scala:25-27`) is the one constant.
   `GatedGoogleSheetsTokenSource.OffMessage` now refers to it, and `SourceReadLimits.isLimitError` (`domain/engine/SourceReadLimits.scala:115`)
   recognises it. A run therefore raises `SourceReadLimitException` and `SourceReadRefusal.fromThrowable` maps it to `UnprocessableEntity` (it is not
   a busy error, so not the 503). The run reports `Source "<name>": Google Sheets is turned off for this account. The source and its data are kept.`
   in its 422 and in the persisted `error_log`. My shard-1 log shows the two refused runs as one WARN each,
   `... source read refused: Source "Sheet": Google Sheets is turned off ...`, with no stack and no ERROR. PASS.
2. **The guard is tightened.** `FeatureFlagSheetsRunSpec.refusedRun` asserts the 422 contains the exact text, and `persistedRunError` reads
   `pipeline_runs.status/error_log` and asserts the same. The red run is committed in `f6f8c47ec`, the green after the fix in
   `evidence/green-run-message-spec.txt`, and the spec passes in my full run. PASS.
3. **Pipeline, route and engine packages run.** Included in my full backend run. No touched file past ~400 lines: `SourceReadLimits.scala` 378 -> 379,
   `FeatureFlagSheetsRunSpec.scala` 233, `FeatureFlags.scala` 31. PASS.

**The executor's follow-up, verified live.** It asked whether the source test/infer routes really refuse earlier with 403 FEATURE_OFF. **They do
not, and they do not need to.** `SourceInferTestOps.inferRest` has no flag check of its own, so an infer on a Sheets connector whose owner has the
flag off reaches the read gate. Probe on the lane backend: an owner-tier user created a Sheets connector, I set that user to free by exact id, then:
- `POST /api/sources/infer` with that `connectorId` answers **422** `{"message":"Google Sheets is turned off for this account. The source and its
  data are kept."}` (before `aac387cdc` this would have been the 502 from `connectorFailure`);
- `POST /api/sources` on the same connector answers 403 `FEATURE_OFF`.

That is what the spec asks of a read ("SHALL fail with the message ... and SHALL NOT call Google": the gate answers before the token provider). The
preview and refresh routes take the same path (`SourceRefreshPreviewOps` -> `connectorFailure`/`namedConnectorFailure`) and now also answer 422 with
the message instead of 502. That is better for the user and consistent with HEL-1964's "a curated refusal is 422". The probe user, and the
connector that cascades with it, were deleted with `buildUserDeleteSql` by exact id, and both counts in `helio_hel2216` are 0.

### Phase 1: Spec Review — PASS

- **Ticket and design.** Every Done-when item and D1–D12 hold, as reported in cycles 1 and 2. The google-sheets-feature-flag requirement "Sheets
  reads refused by the owner's tier, data kept" now holds for every read path it names:
  - source create's first read and infer: 422 with the message;
  - preview and manual refresh: 422 with the message (`FeatureFlagSheetsReadSpec`);
  - pipeline/scheduled run: 422 + persisted `error_log` (`FeatureFlagSheetsRunSpec`);
  - a grantee's run: decided by the connector owner's tier, both directions (`FeatureFlagSheetsRunSpec`).
- **Tasks.** All of them, including 1.2, are delivered as written.
- **Workflow constraints.** C1 is honoured: no expectation in a moved spec changed beyond the two disclosed and accepted ones. C2 is honoured: one
  `FeatureFlagGate`... specifically one `FeatureGate.tierLookup`.
- **Driver brief.**
  - Seam tests: through the API (`FeatureFlagSeamSpec` + `featureFlags.seam.test.tsx` along the real axios -> thunk -> slice -> `useFeature`
    path) and through helio-mcp (fixture-pinned FEATURE_OFF; the success paths are the existing tests; "owner only" is the backend's decision,
    per design D10).
  - Plain-words how-to: `docs/feature-flags.md`, linked from CONTRIBUTING.
  - The frontend holds no tiers or defaults.
  - The deploy change is in `cd-backend.yml` and `infra/deploy-backend.sh`, and is documented. It must be listed plainly in the PR body.

### Phase 2: Code Review — PASS

The cycle 3 code is minimal and follows the existing curated-refusal pattern rather than adding a branch: one constant in the domain, one
alternative added to `isLimitError`, and the token source referring to the constant. `domain.engine` now depends on `domain.features`, a pure
object, which is acceptable inside the domain layer. My gates found no CONTRIBUTING [mechanical] violation in the diff (FQN scan, scala-quality,
lint on changed files). No dead code. No `-n` was hidden this cycle: the commits name CON-313, and my own hook run agrees.

### Phase 3: UI Review — PASS

- e2e: the off and owner-only tile, the full hel514 Sheets flows and the hel2181 tiles pass against the real `Main` with the override, all green.
  Cycle 1's manual check (free user: no tile, stale `?googleSheets=` cleared silently, 403s, no app console errors, no breakage at 1440/768/375)
  still stands. The cycle 2-3 changes touch no frontend file except a comment move.
- The only UI-visible behaviour change this cycle is the run-history error text in the off case, which is now the clear message the spec requires.

### Overall: PASS

### Non-blocking Suggestions

- `.claude/skills/helio-api-contract/SKILL.md`: say the status of a refused Sheets read. Preview, refresh and infer of a Sheets connector whose
  owner has the flag off answer **422** with the turned-off message (previously this would have been a 502); a run's 422 names the source.
- `FeatureFlagSheetsRunSpec` repeats the message literal (`OffText`) instead of using `FeatureFlags.GoogleSheetsOffMessage`. A literal is a
  defensible pin for a test; leave it or switch it.
- The PR body must list plainly:
  - the production-visible `GOOGLE_SHEETS_REDIRECT_URI` addition to both deploy paths;
  - the specs moved to a Sheets-on set-up (D2b);
  - the two accepted expectation changes (the `UserPreferencesCanvasRoutesSpec` strip; fallback tiles 9 -> 8);
  - the `-n` commits under CON-313, with cycle 1's `check:schemas` miss.

### Follow-ups for triage

None.
