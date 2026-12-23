## Evaluation Report — Docs-only re-check (evaluation-5.md)

Reviewed HEAD `df4c6022db80ddb66fc9614130f9e3d556611a3d`. `git diff --stat 2a4076e41..HEAD` lists only three files, so this is a docs-only change:
- `.claude/skills/helio-api-contract/SKILL.md` (1 line)
- `docs/feature-flags.md` (step 4)
- `evaluation-4.md` (committed)

No code, test, schema, script or workflow file changed. The code verdict of evaluation-3.md stands for this HEAD.

Doc gates (fresh, `.concertino/scratch/HEL-2216/eval5/`): `format:check`, `check:openspec`, `check:spec-structure` and `check:repo-integrity` pass.

### Phase 1: Spec Review — PASS

**1. `helio-api-contract/SKILL.md:66`, the HEL-492 lead line.** The executor used its own wording, not my suggested one. I checked each claim against
the code:
- *"Behind the `googleSheets` flag, off for every tier in production; both deploy paths set `GOOGLE_SHEETS_REDIRECT_URI`."* True:
  - `FeatureFlags.GoogleSheets.onFor = Set()`;
  - `cd-backend.yml` and `infra/deploy-backend.sh` set the variable.
- *"While off, start and status answer `403 FEATURE_OFF`, the callback redirects `googleSheets=unavailable` (a fixed `503` with no
  `HELIO_APP_URL`), and disconnect always works."* True:
  - start and status go through `GoogleSheetsOAuthRoutes.whenSheetsOn`;
  - the callback uses the `featureGate.isOn` branch inside the app-origin case, and `case _ => Unavailable` when there is no origin;
  - `disconnectRoute` is ungated.
- *"With the flag on, only start and the callback answer `503 GOOGLE_SHEETS_UNAVAILABLE` when `HELIO_APP_URL` is unset; a flag whose
  `GOOGLE_SHEETS_REDIRECT_URI` or Google client id/secret is missing resolves off."* True for the production process:
  - `FeatureFlagWiring.SheetsSetting` makes the redirect URI and the client id/secret readiness settings, so a missing one turns the flag off for
    every tier.
  - `GoogleSheetsWiring.config` additionally needs only `appOrigin` (`HELIO_APP_URL`).
  - `GoogleSheetsGrantService.start` answers `Left(GoogleSheetsUnavailable)` only when `config` is `None`, and the route answers `Unavailable`
    for `appOrigin.isEmpty`.
  - Both wirings read the same environment in `Main`: `GOOGLE_CLIENT_ID` is `requireEnv` at `Main.scala:135`, and `FeatureFlagWiring.build(sys.env)`.
  - So with the flag on, the only remaining cause of the 503 is a missing `HELIO_APP_URL`.

  The line no longer contradicts its HEL-2216 sub-bullet on line 67.

**2. `docs/feature-flags.md`, "Add a flag" step 4.** It now says:
- the `feature` key makes the Add source picker (`useFeatureGatedBrands`) hide the brand's tile, and so its form, including in the fallback list;
- any other component (Sheets' grant panel, for example) needs its own `useFeature("<name>")` check.

That is exactly what the code does: `useFeatureGatedBrands.ts:16` is the key's only reader, and `GoogleSheetsSourceForm.tsx` gates the grant panel
with `useFeature("googleSheets")`. It is plain and readable without opening the code.

### Phase 2: Code Review — PASS (no code in this diff; evaluation-3.md stands)

### Phase 3: UI Review — PASS (no UI file in this diff; evaluation-3.md stands)

### Overall: PASS

### Non-blocking Suggestions

- The PR body must still list plainly:
  - the production-visible `GOOGLE_SHEETS_REDIRECT_URI` addition to both deploy paths;
  - the specs moved to a Sheets-on set-up;
  - the two accepted expectation changes;
  - the `git commit -n` commits under CON-313 (with cycle 1's `check:schemas` miss).
