## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed HEAD `8048e7565c81f319cf5813fedfdcdda9b92ab24c`. I resolved the base live with `resolve-review-base.sh`: `a7a4c4c5d` (origin/main), exit 0.
- Since skeptic-final-3's HEAD (`9c357c045`), the only change is the test-only round `1095d2780`: 4 files under `backend/src/test/**`, plus
  evidence and reports.
- `git diff --stat 9c357c045..HEAD -- docs .claude frontend helio-mcp backend/src/main` is empty. No app code, doc, schema or migration changed.

### What I verified (with evidence)

**Round-3 change requests (skeptic-final-3.md)**
- **CR1, explicit off: resolved.**
  - `FeatureFlagTestSupport.sheetsOff` is now `sheets("none")`. It is built through the override, like `sheetsOn` and `sheetsOwnerOnly`.
  - `git grep FeatureFlagResolver.default -- backend/src/test` leaves two uses, and neither asserts off:
    - `FeatureFlagResolverSpec:43` checks only the key set;
    - `LoginLockoutRoutesSupport:56` is a parameter default.
  - The main-code defaults are not used by production:
    - `ApiRoutes`, `AuthService`, `MfaService` and `BetaAccessRoutes` default to `FeatureFlagResolver.default`, and services default to `FeatureGate.Closed`;
    - `Main.scala:230` builds the single resolver with `FeatureFlagWiring.build(sys.env)` and passes it through;
    - `FeatureGate.Closed` fails closed whatever `onFor` says, because its tier lookup returns `None`.
- **CR2, shipped-value pins: resolved the way the owner ruled.**
  - The pin "have Google Sheets off for every tier" is removed.
  - The two `FeatureFlagWiringSpec` tests now pass `HELIO_FEATURE_FLAGS=googleSheets=none` explicitly.
  - `FeatureFlagSheetsRunSpec` uses `FeatureFlags.GoogleSheetsOffMessage`, which also clears the round-3 non-blocking note.
- **CR3, proof: my own toggle probe, below.**

**Round-1 and round-2 change requests: still resolved**
- None of these files changed after skeptic-3 checked them line by line.
- I re-read `docs/feature-flags.md`:
  - "Before turning Google Sheets on" lists the redirect URI, the scope and verification, the Sheets API and `HELIO_APP_URL`, then says "only then"
    change the flag. It flags the archived `leftovers.md` step as out of date.
  - "Add a flag" step 4 correctly says the server already filters the brand list.
- The `GOOGLE_SHEETS_REDIRECT_URI` row in `.claude/skills/helio-env-vars/SKILL.md:34` describes the flag-era behaviour.
- The `HELIO_FEATURE_FLAGS` row (`:35`) documents the override format.
- The doc's claim that CD uses `--update-env-vars` and `deploy-backend.sh` uses `--set-env-vars` matches the diff of both files.

**Toggle probe**
- **Setup.**
  - I made a scratch `git worktree add --detach` of `8048e7565` under `/home/matt/Development/helio/.concertino/scratch/HEL-2216/skeptic4/wt`.
  - I applied exactly the documented edit at `FeatureFlags.scala:22`, `onFor = Set()` to `onFor = Set(UserTier.Owner)`. `git diff --stat` showed
    that single file, `1 insertion(+), 1 deletion(-)`.
  - sbt ran as `nice -n 19 sbt -J-Xmx3g`, with the lane `DATABASE_URL`.
- **(a) The 7 HEL-2216 specs under the toggle: green.** Resolver, Wiring, Seam, PayloadConsistency, SheetsRoutes, SheetsRead and SheetsRun gave
  `Suites: completed 7, aborted 0` and `Tests: succeeded 62, failed 0`, exit 0. That is 63 from round 3, minus the one removed pin.
  - Ref: `/home/matt/Development/helio/.concertino/runs/HEL-2216/evidence/.concertino/scratch/HEL-2216/skeptic4/toggle-hel2216-specs.txt`
- **(b) Specs related to Sheets or flags under the toggle: green.** These were `*GoogleSheets*`, `*ConnectorBrand*`, `ConnectorRoutesSpec`,
  `UserPreferencesCanvasRoutesSpec`, `ApiRoutesProtectedAndRegisterSpec`, `CredentialSurfaceEnumerationSpec`, `ConnectorAuth{Shape,Type}Spec` and
  `*LoginLockout*`. Result: `Suites: completed 24`, `Tests: succeeded 230, failed 0`, exit 0.
  - Ref: `.../skeptic4/toggle-sheets-related.txt`
- **(c) Red control: the off cases still test something.** Under the same toggle I pointed `sheetsOff` back at `FeatureFlagResolver.default` and ran
  `FeatureFlagSeamSpec` and `FeatureFlagSheetsRoutesSpec`. Result: `Tests: succeeded 13, failed 7`, exit 1.
  - The 7 failures are the off fixtures, the brand fixtures, `googleSheets` false for everyone, brand left out, start/status 403, connector create
    403, and the case "create for the on tier, then refuse".
  - So the toggle really took effect, and the off assertions do discriminate: they fail when "off" stops being off.
  - Ref: `.../skeptic4/toggle-red-control.txt`
- **(d) All three tiers.** I reverted the control and set `onFor = Set(UserTier.Free, UserTier.Beta, UserTier.Owner)`. The 7 HEL-2216 specs plus the
  Sheets, brand, connector, canvas and register specs gave `Suites: completed 25`, `Tests: succeeded 252, failed 0`, exit 0.
  - Ref: `.../skeptic4/toggle-alltiers.txt`
- **Cleanup.** I removed the scratch worktree with `git worktree remove --force`. `git worktree list | grep -c skeptic4` gives 0.
- I did not re-run the whole backend under the toggle. The evaluator's evaluation-8 accounts for 14,225 + 15 tests across both conditions, and my
  targeted runs cover every spec that names Sheets, brands or flags (`git grep -l` over `backend/src/test`).

**Off cases are meaningful, read from the code**
- `sheets("none")` goes through `applyOverride`, which ends at `acc.updated(name, Set.empty)`.
- `isOn` is `effective.get(name).exists(_.contains(tier))`. The off set therefore resolves exactly as the shipped `Set()` does, through the same
  `isOn`/`forTier`.
- The Wiring test "not warn about HELIO_APP_URL while Sheets is off" still guards the `onForAnyTier &&` condition at `FeatureFlagWiring.scala:22`.

**Other surfaces, re-run fresh**
- Frontend: `npx jest featureFlags sheetsClientGate` in `frontend/` gave `Test Suites: 3 passed`, `Tests: 20 passed`. This covers the seam test that
  feeds the committed `me-*.json` bodies, which `FeatureFlagSeamSpec` asserts the real routes write.
- helio-mcp: `npx jest -c jest.config.cjs googleSheetsSource` at the repo root gave `3 passed`, `19 passed`, including
  `googleSheetsSource.featureOff.test.ts`.
  - My first attempt ran it from `helio-mcp/` without the root config and failed on Babel parsing. That was my invocation, not the code. The root
    config passes.

**Acceptance criteria**
- Skeptic-3 traced all of them, and the application code is byte-identical since then.
- I re-checked the key paths:
  - `FeatureFlags.scala`: one object with name, description and `onFor`.
  - `FeatureFlagResolver`: tiers free, beta and owner; override; readiness forces off.
  - `FeatureGate`: the single lookup, failing closed.
  - `ConnectorRoutes`: the brand list is filtered in one place.
  - `useFeature.ts` and `useFeatureGatedBrands.ts`: the frontend only checks `=== true`, so a missing flag is off.
  - The MCP tool description and the relayed 403.
  - The deploy files add only `GOOGLE_SHEETS_REDIRECT_URI`, so prod stays off through `onFor = Set()` with no override set.
- Status of each criterion:

| AC | Status |
| --- | --- |
| One config object; name, description, tiers | Met |
| Tiers are free, beta, owner | Met |
| **Toggling is a one-line change with no other file to edit** | **Met now**: probes (a), (b) and (d) are green with only that line changed |
| Backend decides and refuses | Met |
| App gets plain on/off; missing is off | Met |
| MCP gets the same refusal | Met |
| Sheets off for every group; tile hidden | Met (`onFor = Set()`; screenshots below) |
| How-to, including deleting a flag | Met (`docs/feature-flags.md`) |
| Tests cover on, off and one group only | Met (`sheetsOn` / `sheetsOff` / `sheetsOwnerOnly`, seam fixtures, e2e owner-only) |

**UI**
- `git diff --stat 8fee006af..HEAD -- frontend e2e schemas` is empty, so the UI is unchanged since skeptic-2 captured it.
- I looked at the persisted screenshots:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2216/evidence/skeptic2-free-addsource-light.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2216/evidence/skeptic2-free-addsource.png` (dark)
- Both show a 4x2 grid with no Sheets tile, no gap and no orphan. Light and dark match.
- The change only removes a tile, so there is no design objection. I did not start servers.

### Verdict: CONFIRM

The round-3 defect is fixed:
- The documented one-line `onFor` edit, for one tier or all three, leaves every Sheets- and flag-related spec green.
- A red control shows that the off cases still fail when "off" is not off.
- The round-1 and round-2 doc fixes still stand.
- No acceptance criterion is unmet.

### Non-blocking notes
- MINOR: a few prose lines describe the current value of the flag:
  - the `HELIO_FEATURE_FLAGS` row in `helio-env-vars/SKILL.md:35` says "(Google Sheets: off for every tier)";
  - the code sample in `docs/feature-flags.md` shows `onFor = Set() // off for every tier`;
  - `design.md:84-85` says "Sheets is off by default in specs, matching production", which is now untrue of the specs.

  None of them breaks the toggle, and design.md is a change artifact. Still, after the owner flips Sheets on, the env-vars parenthetical will be
  stale. Consider rewording it to "keeps its value in `FeatureFlags.scala`" on a later docs pass.
- MINOR: `specs/google-sheets-feature-flag/spec.md` "Requirement: Sheets ships off" no longer has a test pinning it. The owner ruled on this, and the
  value is reviewed in the one-line diff itself. I record it only so the archive reader knows it is deliberate.
- Carried from evaluation-8: the executor's full-suite shard patterns skip suites that sit directly in `com.helio.api.routes`. The evaluator closed
  that gap for this PR. This is a tooling note for future lanes, not this PR.
