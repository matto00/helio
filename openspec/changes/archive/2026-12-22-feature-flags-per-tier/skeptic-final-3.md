## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD `9c357c045bf0a300fbdd995e81f98fe4153e7d76`. The base was resolved live with `resolve-review-base.sh`: `a7a4c4c5d` (origin/main), with
nothing newer on main. Since `2960fcd7d`, the only changes are docs, reports and the one comment line at `Main.scala:307`
(`git diff --stat 2960fcd7d..HEAD`). No frontend file changed after that commit. No migration is in the diff.

### What I verified (with evidence)

**Round 1 and round 2 change requests: resolved, and the docs match the code**
- R1 CR1:
  - `docs/feature-flags.md:45-62` has "Before turning Google Sheets on": the redirect URI, the consent scope and verification, the Sheets API, and
    `HELIO_APP_URL`, then "only then" change the flag. It warns that the archived `leftovers.md` step is out of date.
  - "Add a flag" step 4 (`:79-83`) now says correctly that the server already filters the brand list.
- R1 CR2: the contract skill's HEL-2216 bullet gives the read refusal as `422 {message}` (it used to be 502), names a run's 422 and run error, and
  sets it apart from the caller-side `403 FEATURE_OFF`.
- R2 CR1:
  - The `GOOGLE_SHEETS_REDIRECT_URI` row in the env-vars skill now says: unset means the flag resolves off, and the route answers are in the
    contract table. It says the console steps come before the **flag** is turned on.
  - The `Main.scala:307` comment now says `403 FEATURE_OFF`.
- I checked the new branch table in `helio-api-contract/SKILL.md` against the code:
  - Redirect URI missing: `FeatureFlagWiring.SheetsSetting` gives Missing, so the flag is off for every tier and start/status answer 403
    (`whenSheetsOn`). The callback is the fixed 503, because `GoogleSheetsWiring.config` needs `redirectUri`, so `service.available = false` and the
    `case _ => Unavailable` arm runs (`GoogleSheetsOAuthRoutes.scala:112`). Skeptic-2 had predicted a 302 here; the code says 503, and the table
    is right.
  - `HELIO_APP_URL` missing with the flag on: start hits `appOrigin.isEmpty` and answers 503. Status does not check the origin and answers 200.
  - Client id or secret missing: `requireEnv` at `Main.scala:135-136`.
  - Every row matches.
- Prod safety of the deploy change:
  - `cd-backend.yml` and `infra/deploy-backend.sh` add only `GOOGLE_SHEETS_REDIRECT_URI`.
  - `FeatureFlags.GoogleSheets.onFor = Set()`, and neither deploy path sets `HELIO_FEATURE_FLAGS`. Readiness can only turn a flag off
    (`FeatureFlagResolver.build`), so Sheets stays unreachable in prod.
- MCP: `googleSheetsSource.featureOff.test.ts` relays the committed `sheets-feature-off.json` body, which `FeatureFlagSeamSpec` asserts the real
  route writes. The tool description and the doc match.

**Acceptance criteria traced** (backend `FeatureFlags.scala`, `FeatureFlagResolver.scala`, `FeatureFlagWiring.scala`, `FeatureGate.scala`; route,
service and token-source gates; `UserResponseAssembler`; frontend `useFeature.ts`, `useFeatureGatedBrands.ts`, `brandForms.ts`,
`GoogleSheetsSourceForm.tsx`, `useOAuthReturn.ts`)

| Acceptance criterion | Status |
| --- | --- |
| One config object; name, description and tiers on each flag | Met |
| Tiers free, beta and owner | Met |
| The backend decides and refuses | Met |
| The app gets plain booleans, and a missing key is off | Met |
| MCP gets the same refusal | Met |
| Sheets is off for every group and its tile is hidden | Met |
| How-to, including deleting a flag | Met |
| Tests cover on, off and owner-only | Met |
| **"Turning a feature on or off for a group is a one-line change, with no other file to edit"** | **NOT met** (below) |

**The one-line toggle, measured** (probe on a detached scratch worktree of this HEAD, never on the reviewed worktree; removed afterwards)
- I applied exactly the edit that `docs/feature-flags.md:24-25`, `design.md:52` and the `FeatureFlags.scala` comment document:
  `onFor = Set()` becomes `onFor = Set(UserTier.Owner)`. That was the only diff.
- With that edit, 7 HEL-2216 specs ran in two runs of `nice -n 19 sbt -J-Xmx3g testOnly`. **14 tests failed in 6 spec files:**
  - `FeatureFlagResolverSpec:26`: "have Google Sheets off for every tier".
  - `FeatureFlagSeamSpec`:
    - "match the committed fixtures for Sheets off" (`me-off-owner.json`: `googleSheets: true` came back where `false` was expected);
    - the brand fixtures.
  - `FeatureFlagSheetsRoutesSpec`, 4 tests: carry false for everyone, brand left out, start/status 403, connector create 403.
  - `FeatureFlagSheetsReadSpec`, 4 tests: refresh refused, preview refused, the connector and source create refused for an owner-tier user, and the
    case "create for the on tier, then refuse".
  - `FeatureFlagSheetsRunSpec`: "fail when the connector owner has the flag off".
  - `FeatureFlagWiringSpec`, 2 tests: "off for every tier when nothing is set", and "not warn about HELIO_APP_URL while off".
  - Evidence:
    - `/home/matt/Development/helio/.concertino/runs/HEL-2216/evidence/.concertino/scratch/HEL-2216/skeptic3-toggle-probe-sbt.txt`
      (3 failed / 22);
    - `/home/matt/Development/helio/.concertino/runs/HEL-2216/evidence/.concertino/scratch/HEL-2216/skeptic3-toggle-probe-sbt-2.txt`
      (11 failed / 41).
- Control: the same 7 specs with the edit reverted give `Suites: completed 7`, `Tests: succeeded 63, failed 0`, exit 0. Evidence:
  `/home/matt/Development/helio/.concertino/runs/HEL-2216/evidence/.concertino/scratch/HEL-2216/skeptic3-toggle-probe-control.txt`.
- The failure is deterministic, not flaky.
- Root cause:
  - `FeatureFlagTestSupport.sheetsOff = FeatureFlagResolver.default`. That is the **shipped config object**, not an explicit "off" resolver.
  - Every "Sheets off" spec, and the `me-off-*.json` seam fixtures it pins, therefore asserts whatever `onFor` ships with.
  - `FeatureFlagResolverSpec:26` and `FeatureFlagWiringSpec` also pin the shipped value directly.

**UI:** the frontend tree has not changed since `2960fcd7d` (diff stat above). I looked at skeptic-2's persisted screenshot
`/home/matt/Development/helio/.concertino/runs/HEL-2216/evidence/skeptic2-free-addsource.png`: an 8-tile 4x2 grid with no Sheets tile and no gap.
The change only removes a tile, and I have no design objection. I did not start servers this round.

### Verdict: REFUTE

This is the AC "a one-line change, with no other file to edit", and it is also spec `specs/feature-flags/spec.md:10`. The owner asked for it to be
"trivial to toggle". The how-to the driver will use to explain the toggle says "One line, reviewed like any change". In fact, the documented
one-line edit turns CI red with 14 failures across 6 test files, and nothing tells the reader which tests to edit or why.

### Change Requests

1. **Make the test "off" case independent of the shipped config object, so the documented one-line `onFor` edit keeps CI green.**
   - `backend/src/test/scala/com/helio/testsupport/FeatureFlagTestSupport.scala:23`: build `sheetsOff` explicitly, for example
     `sheets("none")` via the override, as `sheetsOn` and `sheetsOwnerOnly` already are. Do not use `FeatureFlagResolver.default`.
   - Then every "off" spec, and the `me-off-*.json` / `brands-off.json` seam, tests "off" rather than "whatever ships".
   - Check any other spec that relies on the `ApiRoutes`, `AuthService`, `MfaService` or `BetaAccessRoutes` default resolver, or on
     `FeatureGate.Closed`, to mean "Sheets off" while asserting an off-only outcome for an owner-tier user. Give each one an explicit off resolver.
2. **Decide on the shipped-value pins, and make the docs say so.**
   - The pins are `FeatureFlagResolverSpec.scala:25-27` "have Google Sheets off for every tier" and the two `FeatureFlagWiringSpec` tests that
     assume the code default is off ("off for every tier when nothing is set", "not warn about HELIO_APP_URL while off").
   - Either rewrite them so they do not depend on the shipped `onFor`:
     - the wiring tests can pass an explicit `HELIO_FEATURE_FLAGS=googleSheets=none`, or build from a test flag;
     - the "off for every tier" pin can be dropped, since the shipped value is reviewed in the one-line diff itself.
   - Or keep a single deliberate pin and state it in `docs/feature-flags.md` "Turn a flag on or off" and in `FeatureFlags.scala`'s comment, so the
     toggle is honestly "the `onFor` line plus the matching line in `FeatureFlagResolverSpec`". That would need the AC wording settled with the
     owner.
   - The first option fits the AC as written.
3. **Prove it.**
   - On a scratch copy, apply `onFor = Set(UserTier.Owner)`, and separately all three tiers. Run the HEL-2216 specs (the 7 above plus
     `GoogleSheetsOAuthStartSpec`, `GoogleSheetsConnectorRoutesSpec`, `ConnectorBrandRoutesSpec`, `ConnectorRoutesSpec` and
     `GoogleSheetsSourceFlowSpec`), plus the frontend seam and `sheetsClientGate` jest files.
   - Save the runner output whole as evidence. A green run with only that one line changed is the acceptance signal.

### Non-blocking notes
- `FeatureFlagSheetsRunSpec` still repeats the off-message literal (noted by the evaluator and skeptic-1). MINOR.
- The rest of the change looks sound: the owner-tier decision for reads at the token source covers the no-viewer paths, the gate fails closed, and
  disconnect is always allowed.
