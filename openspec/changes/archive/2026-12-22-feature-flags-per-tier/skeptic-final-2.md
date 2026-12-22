## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `8fee006af02aa7d25322c6ac0957fb2289eaba5e` against the live-resolved base `a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6`
(`resolve-review-base.sh`, exit 0; `origin/main` is an ancestor of HEAD, so nothing is left to merge). Inputs: ticket.md, design/specs/tasks,
the driver brief `p2216.txt`, skeptic-final-1.md and evaluation-3/5.md. I read all of these as claims.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=feature/feature-flags-per-tier/HEL-2216`.

**Scope of the change since round 1.** `git diff --stat d8f9347e6..HEAD` lists only these files:
- `.claude/skills/helio-api-contract/SKILL.md`
- `docs/feature-flags.md`
- `evaluation-4.md`, `evaluation-5.md` and `skeptic-final-1.md`

No code changed since round 1. The diff has no migration (`git diff --name-only` has no `db/migration` entry). No source file was created or grown past
about 400 lines: `Main.scala` is 380 lines, `SourceService.scala` 352 and `ConnectorEntityService.scala` 266.

**Round-1 change requests**
- **CR1** (`docs/feature-flags.md`) is resolved.
  - Lines 45-62 add "Before turning Google Sheets on": the redirect URI, the scope and verification, the Sheets API, `HELIO_APP_URL`, and "only then
    change `onFor`". They state that both deploy paths already set the variable, so the flag is the only switch. They also flag the archived
    `leftovers.md` step as out of date.
  - Step 4 of "Add a flag" is now accurate. The server already filters `GET /api/connector-brands`. `useFeatureGatedBrands.ts` is the only reader of the
    `feature` key, and the grant panel has its own `useFeature` check (`GoogleSheetsSourceForm.tsx`).
- **CR2** (contract skill) is resolved. The HEL-2216 sub-bullet now says a refused read is a read-limit-class `422 {message}` on refresh, preview and
  infer (it was 502), and never `FEATURE_OFF`. It matches the `SourceReadLimits.isLimitError` change.
- The rewritten HEL-492 lead line in the contract skill also matches the code: `whenSheetsOn` is on start and status, the callback flag branch is
  inside the app-origin case, and disconnect has no gate.

**Acceptance criteria, traced to code (re-read cold)**
- **One config object.** `domain/features/FeatureFlags.scala` declares `FeatureFlag(name, description, onFor)`. `GoogleSheets` has
  `onFor = Set()`, and `all = Vector(GoogleSheets)`.
- **Groups are the existing tiers.** `FeatureFlagResolver.Tiers` maps free, beta and owner. No new tier is added.
- **A one-line toggle.** Only the `onFor` line changes, and `UserTier` is already imported in that file.
- **The backend decides and refuses.**
  - `FeatureGate` fails closed.
  - It is used in `GoogleSheetsOAuthRoutes.whenSheetsOn` and the callback branch, `ConnectorEntityService.requireSheetsOn` (create and
    config/baseUrl update), `SourceService.normalizeForConnector` (source create) and `GatedGoogleSheetsTokenSource`.
  - Reads are decided on the connector owner's tier, and the constructors are private, so no ungated token source can be built.
- **Plain booleans with the user.** `UserResponseAssembler` takes `featureFlags` as a required parameter and fills it with `forTier(user.tier)`.
- **The frontend holds no rules.** `useFeature` returns `features?.[name] === true`. `useFeatureGatedBrands` only checks the boolean. The fallback
  brand list no longer contains Sheets.
- **MCP gets the same refusal.** `googleSheetsSource.featureOff.test.ts` replays the committed `sheets-feature-off.json` 403 body.
- **Sheets is off for every tier and its tile is hidden.** `ConnectorBrandRegistry.visible` filters the list in one place.
- **The how-to** has the add steps, the delete-when-live step, the override, and the console steps.
- **Tests cover off, on for all, and on for one tier.** `FeatureFlagSheetsRoutesSpec`, `FeatureFlagSeamSpec` and `featureFlags.seam.test.tsx` cover
  all three. `scripts/e2e-backend.sh` turns Sheets on for the owner tier only.

**Gates I re-ran myself** (full output in `.concertino/scratch/HEL-2216/skeptic2/`)
- `cd frontend && nice -n 19 npm ci`: exit 0.
- Frontend jest, 3 workers, on the featureFlags, Sheets, AddSourceModal, ConnectorSelectField, brand and App Sheets-return suites:
  `Test Suites: 23 passed`, `Tests: 245 passed`, exit 0.
- helio-mcp `googleSheetsSource*` from the root jest: 3 suites and 19 tests pass, `featureOff` included.
- `nice -n 19 sbt -J-Xmx3g testOnly` on FeatureFlagResolverSpec, FeatureFlagWiringSpec, FeatureFlagSeamSpec, FeatureFlagSheetsRoutesSpec,
  FeatureFlagSheetsReadSpec, FeatureFlagSheetsRunSpec, FeatureFlagPayloadConsistencySpec and GoogleSheetsOAuthStartSpec:
  `Suites: completed 8, aborted 0`, `Tests: succeeded 75, failed 0`, exit 0.

**Live app (shipped default: `start-servers.sh` with no override, lane DB `helio_hel2216`; `assert-phase.sh servers` PASS)**
- A newly registered free user gets `features: {"googleSheets": false}` from both register and `/me`.
- `GET /api/connector-brands` lists 8 ids and no `google_sheets`.
- `POST /api/google-sheets/oauth/start` and `GET /api/google-sheets/oauth` each answer `403 {"code":"FEATURE_OFF",...}`.
- A Sheets connector create answers 403 `FEATURE_OFF`, and the connector list stays `[]`.
- `DELETE /api/google-sheets/oauth` answers 204.
- Add source modal, dark and light: an 8-tile 4x2 grid with no Sheets tile, no gap left where it was, and matching parity in both themes. Screenshots:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2216/evidence/skeptic2-free-addsource.png` (dark)
  - `/home/matt/Development/helio/.concertino/runs/HEL-2216/evidence/skeptic2-free-addsource-light.png` (light)
- This PR adds no new styling.
- Clean-up:
  - I deleted the test user by exact id with `buildUserDeleteSql`; a count afterwards returns 0.
  - I stopped the servers with `stop-servers.sh`; both ports answer 000.
  - The browser was logged out and its theme restored to dark.

**Prod with `GOOGLE_SHEETS_REDIRECT_URI` set and no override.**
- `FeatureFlagWiring.build` can only switch a flag off. With `onFor = Set()` the flag is off for every tier.
- Both deploy paths add only the redirect URI, with no `HELIO_FEATURE_FLAGS`. Sheets stays unreachable.

**Code against docs: one remaining mismatch** (see the change request).
- `.claude/skills/helio-env-vars/SKILL.md:34`, the `GOOGLE_SHEETS_REDIRECT_URI` row, was edited in this PR.
- In this binding reference (CLAUDE.md: "Read it before reading, adding or changing one"), the row still describes the pre-flag world in three places:
  1. **"unset ... the flow is off, `POST /api/google-sheets/oauth/start` and the callback answer `503 GOOGLE_SHEETS_UNAVAILABLE`"** is wrong now.
     - With the variable unset, `FeatureFlagWiring.SheetsSetting` marks the flag `Missing`, and the resolver makes it off for every tier.
       `FeatureFlagWiringSpec` "resolve Sheets off for everyone ... when the redirect URI is missing" asserts this.
     - `whenSheetsOn` then answers **`403 FEATURE_OFF`** for start and status.
     - The callback, with `HELIO_APP_URL` set and a signed-in user, is a **302 `googleSheets=unavailable`**, not a 503.
     - The 503 now comes only from a missing `HELIO_APP_URL` while the flag is on. The contract skill (line 66) and `docs/feature-flags.md` both say so
       correctly, so the env-var skill contradicts both of them.
     - `GoogleSheetsOAuthStartSpec`'s "503 when the redirect URI is not configured" passes only because its fixture forces a Sheets-on resolver whatever
       the redirect is. Production can never be in that state.
  2. **"Before it is ever set the owner must add that redirect URI and the `spreadsheets.readonly` scope ... (the steps are in the HEL-514 change's
     `leftovers.md`)"** gives the wrong condition.
     - This PR sets the variable in both deploy paths, and the console steps are not needed before that deploy.
     - They are needed before the **flag** is turned on. That is the exact distinction round-1 CR1 fixed in `docs/feature-flags.md`.
     - The row also sends the reader only to `leftovers.md`. `docs/feature-flags.md:60-62` itself calls that file's last step out of date.
  3. **"With the flag on and this variable set, setting it is what lets `POST /api/google-sheets/oauth/start` run."** contradicts itself ("with this
     variable set, setting it ...").
- The same stale claim appears in a code comment at `backend/src/main/scala/com/helio/app/Main.scala:307`: "the Sheets grant is off (503
  GOOGLE_SHEETS_UNAVAILABLE) while this is unset".

### Verdict: REFUTE

The code ships. Every acceptance criterion traces to code, the gates I re-ran are green, the live default is off for everyone, and the round-1 CRs are
truly resolved. One reference doc that this PR edited still contradicts the code and the PR's own how-to. It describes the wrong refusal and the wrong
precondition for the console steps, in the env-var reference an agent or the owner reads before touching production. This is the same class of defect
as round-1 CR1 and CR2, it is docs-only, and it is narrow.

### Change Requests

1. **`.claude/skills/helio-env-vars/SKILL.md:34` (`GOOGLE_SHEETS_REDIRECT_URI` row): make the row match the flag-era behaviour.**
   - Replace "unset (or with `HELIO_APP_URL` or the Google client id/secret missing) the flow is off, ... answer `503 GOOGLE_SHEETS_UNAVAILABLE`" with
     the actual split:
     - unset, or with the client id/secret missing: the `googleSheets` flag resolves off for every tier, with one startup WARN. Start and status answer
       `403 FEATURE_OFF`, and the callback redirects `googleSheets=unavailable`.
     - only `HELIO_APP_URL` missing while the flag is on: start and the callback answer `503 GOOGLE_SHEETS_UNAVAILABLE`.
   - Replace "Before it is ever set the owner must ..." with "Before the `googleSheets` flag is turned on for any tier the owner must ...". Point to
     `docs/feature-flags.md` "Before turning Google Sheets on" rather than only to the archived `leftovers.md`.
   - Delete or rewrite the self-contradictory sentence "With the flag on and this variable set, setting it is what lets ... start run".
   - In the same commit, update the comment at `backend/src/main/scala/com/helio/app/Main.scala:307`. Unset now makes the flag off (403
     `FEATURE_OFF`), not a 503. This is comment-only, with no behaviour change.

### Non-blocking notes
- `GoogleSheetsOAuthStartSpec` "answer 503 GOOGLE_SHEETS_UNAVAILABLE when the redirect URI is not configured" now tests a state production cannot
  reach, because the fixture forces Sheets on. It would be clearer to rename it or to add a one-line comment saying so. Not required.
- Round-1 notes still apply:
  - the backend red is compile-only for the route gates;
  - the PR body must list both deploy-path edits as visible in production, that `deploy-backend.sh` wipes a hand-set `HELIO_FEATURE_FLAGS`, the specs
    moved to a Sheets-on set-up, and the CON-313 `-n` commits.
- MCP seam: the "off" case replays the pinned 403 body, and "on for one group" is a backend-only decision. I accept this as meeting the brief.

### Follow-ups for triage
None.
