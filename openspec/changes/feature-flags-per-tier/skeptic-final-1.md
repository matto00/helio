## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `d8f9347e6ba1a38a2d35fa3a6bc9cfa3b1c8b2de` against the live-resolved base `a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6`
(`resolve-review-base.sh`, exit 0). Inputs: ticket.md, proposal/design/specs/tasks, evaluation-1..3.md (read as claims), and the driver brief
`.concertino/scratch/driver/prompts/p2216.txt`.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=feature/feature-flags-per-tier/HEL-2216`.

**Acceptance criteria, traced to code**
- One config object, each flag with name, description and tiers: `backend/.../domain/features/FeatureFlags.scala` (`FeatureFlag(name, description, onFor)`, `all`).
- Groups are the existing tiers: `FeatureFlagResolver.Tiers` maps `free|beta|owner` to `UserTier`. No new tier.
- One-line toggle: `onFor = Set()` -> `Set(UserTier.Owner)`. `UserTier` is already imported in that file, so it really is one line in one file.
- The backend decides and refuses: `FeatureGate` (one tier lookup, `FeatureGate.tierLookup`, fails closed). It is used by `GoogleSheetsOAuthRoutes.whenSheetsOn`
  (start, status, callback), `ConnectorEntityService.requireSheetsOn` (create, config/baseUrl update), `SourceService.normalizeForConnector` (source create) and
  `GatedGoogleSheetsTokenSource` (every read, keyed on the connector owner's tier).
- The app gets plain booleans with the user: `UserResponse.features` is filled by `UserResponseAssembler` from the one resolver. The required constructor
  parameter covers register, login, MFA, beta redeem and `/me`.
- The frontend holds no rules: `useFeature` is `features?.[name] === true`. `git grep` over `frontend/src` (tests excluded) finds no tier comparison and no
  default. The only flag names are `useFeature("googleSheets")` at the two components it hides and `feature: "googleSheets"` on the Sheets brand-form entry.
  The fallback brand list no longer contains Sheets, so the tile cannot flash before the list loads.
- MCP gets the same refusal: `googleSheetsSource.featureOff.test.ts` replays the committed `sheets-feature-off.json` 403 body. The tool text names
  `FEATURE_OFF` and says not to retry.
- Sheets is off for every group and its tile is hidden: config `onFor = Set()`, `ConnectorBrandRegistry.visible`.
- How-to with a delete-the-flag step: `docs/feature-flags.md` ("Delete a flag once the feature is live for everyone"). It is linked from CONTRIBUTING.
- Tests for on, off and one-group-only: `FeatureFlagSheetsRoutesSpec`, `FeatureFlagSeamSpec` and `featureFlags.seam.test.tsx` each cover off, on for all, and
  owner only.

**Gates I re-ran myself** (outputs under `.concertino/scratch/HEL-2216/skeptic-*.txt`)
- `nice -n 19 sbt -J-Xmx3g testOnly` on the 7 new backend specs (FeatureFlagResolverSpec, FeatureFlagWiringSpec, FeatureFlagSeamSpec,
  FeatureFlagSheetsRoutesSpec, FeatureFlagSheetsReadSpec, FeatureFlagSheetsRunSpec, FeatureFlagPayloadConsistencySpec): `Suites: completed 7`,
  `Tests: succeeded 63, failed 0`.
- Frontend jest, after `npm ci`, 3 workers, the featureFlags, Sheets, AddSourceModal, ConnectorSelectField and brand suites: 23 suites, 245 tests, all pass.
- helio-mcp `googleSheetsSource*` (root jest): 3 suites, 19 tests, all pass.
- For the full suite I relied on the evaluator's pasted cycle-3 shard totals (14,241 / 0 failed) rather than re-running them.

**Red/mutation evidence.**
- The client red runs are behavioural: `red-client-gate-stdout.txt` 5 failed/8, `red-frontend-jest.txt` 2 failed/14, `red-helio-mcp-jest.txt` 1 failed/3.
- `red-backend-sbt.txt` is only a compile red (`FeatureFlagResolver is not a member`), which is weak.
- The run-guard red (`red-run-message-spec.txt`, 2 FAILED) and its mutation run (`guard-mutation-run-spec.txt`, 2 FAILED) are real, behavioural reds.
- The route specs assert exact 403/`FEATURE_OFF` bodies per tier, so removing a gate would fail them by construction. I did not mutate code (read-only role).

**Live app** (lane DB `helio_hel2216`; backend started with `scripts/e2e-backend.sh lane-start`, which sets `googleSheets=owner` plus a redirect URI;
frontend via `start-servers.sh`; `assert-phase.sh servers` -> PASS)
- Backend log: `HELIO_FEATURE_FLAGS: flag 'googleSheets' is on for owner`, plus the one D2a `HELIO_APP_URL` WARN.
- Free user:
  - `/me` returns `features: {googleSheets: false}`, and the brand list has 8 entries with no `google_sheets`.
  - `POST /oauth/start`, `GET /oauth` and Sheets connector create each answer `403 {"code":"FEATURE_OFF",...}`.
  - `DELETE /oauth` answers 204.
- Owner user:
  - `/me` returns `googleSheets: true`, and the brand list includes `google_sheets`.
  - Start answers `503 GOOGLE_SHEETS_UNAVAILABLE`, as expected with no `HELIO_APP_URL`.
  - Connector create answers 201, and a source create stores the source with the no-grant `fetchError`.
- I then set that owner to free by exact id. On the kept source, refresh and preview both answer **422** with "Google Sheets is turned off for this
  account. The source and its data are kept." (preview prefixes `Source "SkSheet": `). The source still lists. In the UI, Refresh source shows the message
  in the existing inline-error alert. Screenshots (scratch only, not load-bearing for the change requests): `skeptic-free-light.png` (8-tile 4x2 grid, no
  Sheets), `skeptic-owner-dark.png` and `skeptic-owner-light.png` (9 tiles, Sheets last), `skeptic-sheets-refresh-off-dark.png`.
- With Sheets off, the REST form showed "No REST Connector yet" for a user whose only connector is a Sheets one. That is D7a working.
- This PR adds no new styling. The tile grid and the refusal surface reuse existing components, and both themes render cleanly.
- Test users were deleted with `buildUserDeleteSql` by exact id: user and connector counts are 0. Servers were stopped with `stop-servers.sh`, and both
  ports answer 000. No stray sbt is running.

**Prod with `GOOGLE_SHEETS_REDIRECT_URI` set and no override.**
- In `FeatureFlagWiring.build`, readiness only switches a flag off; it never turns one on. With `onFor = Set()` and no `HELIO_FEATURE_FLAGS`, the effective
  set is empty for every tier.
- `FeatureFlagSheetsRoutesSpec` runs that exact shape: `offRoutes` = shipped default resolver with `redirect = Some(RedirectUri)` and an app origin. It
  asserts `/me` false, no Sheets brand, start/status 403, and the callback redirect `unavailable`.
- `cd-backend.yml` (`--update-env-vars`) and `infra/deploy-backend.sh` (`--set-env-vars`) add only the redirect URI and no `HELIO_FEATURE_FLAGS`.
- Sheets stays unreachable. The deploy-path change must be listed plainly in the PR body. The evaluator says so too.

**422 vs 403 for refused reads.**
- The spec requirement "Sheets reads refused by the owner's tier" asks for the message and no Google call. It names no status.
- 403 `FEATURE_OFF` is for the *caller's* gated routes. A read is decided on the *owner's* tier, and putting the off message into `isLimitError` makes it a
  curated read refusal. On preview, refresh and infer, a curated read refusal is already a 422 everywhere else (HEL-1964 / the read-limits line of the
  contract skill).
- So 422 is acceptable, and it is better than the 502 it replaces.
- **But the contract skill does not say it** (CR 2).

**No migrations** in the diff. No source file created or grown past ~400 lines. CONTRIBUTING.md grew from 410 to 415 lines, but it is a doc, not a source file.

### Verdict: REFUTE

The code ships. The two docs that the brief calls deliverables do not yet tell their readers what they need. Both fixes are narrow and docs-only.

### Change Requests

1. **`docs/feature-flags.md`: say that Sheets needs the Google console steps before its flag is turned on.**
   - The brief says the driver will use this how-to to explain the toggle to the owner, and the ticket's Agent notes say "The Google console steps are still
     needed first".
   - This PR moves the "last switch" from `GOOGLE_SHEETS_REDIRECT_URI` to the flag. Production will now already have the variable and the client id and
     secret, so the readiness check passes, and flipping `onFor` (or `HELIO_FEATURE_FLAGS=googleSheets=owner`) turns Connect on immediately.
   - If the console steps are not done, Connect sends the user to a Google error page (HEL-514 `leftovers.md` step 5 warns of exactly this).
   - The how-to says nothing about it. Its only "setup" talk is the three environment settings, which production will already have. design.md D11 knows
     ("console steps + the one-line flag edit"), but the doc the owner reads does not.
   - Fix: add a short "Before turning Google Sheets on" list to `docs/feature-flags.md`, in plain words:
     - add the authorized redirect URI `https://api.helioapp.dev/api/google-sheets/oauth/callback` on the sign-in OAuth client;
     - add the `spreadsheets.readonly` scope to the consent screen and complete Google's verification;
     - enable the Sheets API;
     - only then change `onFor` or set the override.
   - Or link to those steps, if they are moved somewhere durable. Do not link only to an archived `leftovers.md` whose step 5 now gives the opposite
     advice (it says setting the variable is what turns Connect on).
   - Also correct step 4 of "Add a flag": "or the client will not hide it" is inaccurate. The server already leaves a flagged brand out of
     `GET /api/connector-brands`. The client entry is a second guard, for the form and the grant panel.

2. **`.claude/skills/helio-api-contract/SKILL.md`: state the status of a refused Sheets read.**
   - The HEL-2216 bullet says reads "fail with" the turned-off message but gives no status code.
   - The live probe shows refresh and preview answer **422** (`{"message": ...}`), and the evaluator saw the same on infer. Before this change a failed
     read here was a 502.
   - The brief requires changed response behaviour to be documented in the skill in the same PR.
   - Fix: one clause, for example "a read-limit-class refusal: `422` with the message on refresh, preview and infer; a run's error and 422 name the source;
     never `FEATURE_OFF`". Name the difference from the caller-side 403 explicitly, so an MCP or client reader does not expect `FEATURE_OFF` there.

### Non-blocking notes
- helio-mcp seam covers off only (fixture-pinned 403 body). "On" is the pre-existing tool tests, and "on for one group" is a backend decision with no MCP
  behaviour of its own (design D10). I accept this as meeting the brief's "through helio-mcp".
- The backend red (`red-backend-sbt.txt`) is compile-only. The behavioural proof of the route gates rests on exact-assertion specs rather than a recorded
  mutation. The run guard does have a recorded red and a recorded mutation.
- `FeatureFlagSheetsRunSpec` repeats the message literal rather than referencing `FeatureFlags.GoogleSheetsOffMessage` (the evaluator noted it too).
  It is fine as a pin.
- The PR body must list:
  - both deploy-path edits (prod-visible);
  - that `deploy-backend.sh` wipes a hand-set `HELIO_FEATURE_FLAGS`;
  - the specs moved to Sheets-on set-up;
  - the two accepted expectation changes;
  - the CON-313 `-n` commits.

### Follow-ups for triage
None.
