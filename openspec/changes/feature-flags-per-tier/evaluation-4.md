## Evaluation Report — Re-check after the final-gate REFUTE (evaluation-4.md)

Reviewed HEAD `2a4076e418c2ee4b2fe91c0d7c65a5097e7c5109`.

**Scope: docs only.** `git diff --stat 2960fcd7d..HEAD` lists four files:
- `.claude/skills/helio-api-contract/SKILL.md` (1 line);
- `docs/feature-flags.md` (+23/-2);
- `evaluation-3.md` and `skeptic-final-1.md`.

No code, test, schema, script or workflow file changed, so cycle 3's code verdict (evaluation-3.md, 14,241 backend tests, full jest, build, e2e)
stands for this HEAD.

**Doc gates (fresh, `.concertino/scratch/HEL-2216/eval4/`).** `format:check`, `check:openspec`, `check:spec-structure`, `check:repo-integrity` and
`check:no-credential-leak` all pass.

### Phase 1: Spec Review — FAIL

I checked each new or changed doc sentence against the code and the archived source it cites.

**Accurate:**
- `docs/feature-flags.md` "Before turning Google Sheets on":
  - Steps 1–4 match `openspec/changes/archive/2026-12-21-google-sheets-config-ui-mcp/leftovers.md:48-53`.
  - Step 5 and the closing paragraph correctly say that the archived step 5 ("setting `GOOGLE_SHEETS_REDIRECT_URI` turns Connect on") is now out of date.
  - The section is readable without reading code.
- `helio-api-contract/SKILL.md:67`, the new 422 sentence:
  - Refresh, preview and infer answer `422 {message}` (I probed infer live in cycle 3: 422 with the message).
  - Preview names the source: `SourceRefreshPreviewOps.previewRest` -> `namedConnectorFailure`.
  - A run answers 422 and stores the text: `FeatureFlagSheetsRunSpec.persistedRunError`.

**Not accurate:**

1. **`.claude/skills/helio-api-contract/SKILL.md:66` is now wrong**, and this PR is what made it wrong. Its text is the old HEL-492 lead line:
   - "OFF in production for now (`GOOGLE_SHEETS_REDIRECT_URI` unset): start answers `503 GOOGLE_SHEETS_UNAVAILABLE`, so the UI's Connect says
     'not available yet'"
   - "... status and disconnect always work"

   After this PR:
   - Both deploy paths set `GOOGLE_SHEETS_REDIRECT_URI` (`cd-backend.yml`, `infra/deploy-backend.sh`).
   - In production, start and status answer `403 FEATURE_OFF` because the flag is off (`GoogleSheetsOAuthRoutes.whenSheetsOn`).
   - There is no Connect button in production at all: the tile is hidden.

   The line therefore contradicts its own HEL-2216 sub-bullet on line 67. This is the endpoint reference CLAUDE.md says to read before calling a
   route, so a reader trusting line 66 gets production behaviour wrong.
2. **`docs/feature-flags.md` "Add a flag" step 4 overstates what the `feature` key guards.**
   - The key is read in exactly one place: `useFeatureGatedBrands` (`frontend/src/features/sources/ui/useFeatureGatedBrands.ts:16`), which
     filters the brand tiles `AddSourceModal` offers (the server list or the fallback list). The brand form is reachable only through that tile,
     so it is covered indirectly.
   - The grant panel is not gated by the key. It is gated by `useFeature("googleSheets")` directly in `GoogleSheetsSourceForm.tsx`.
   - The step says the key guards "the brand form, the grant panel and the brand lists that do not come from that route". A future flag author who
     follows that would believe one `feature` key hides their brand's other components, which it does not. This is the sentence the final gate
     asked to make accurate.

### Phase 2: Code Review — PASS (unchanged since evaluation-3.md; no code in this diff)

### Phase 3: UI Review — PASS (unchanged; no UI file in this diff)

### Overall: FAIL

### Change Requests

1. **`.claude/skills/helio-api-contract/SKILL.md:66`.** Replace the lead line's production statement so it matches the code. For example:
   "Google Sheets read-only grant (HEL-492; owner of this section: the grant, not the Sheets connector). Behind the `googleSheets` feature flag
   (HEL-2216, off for every tier in production; `GOOGLE_SHEETS_REDIRECT_URI` is set by both deploy paths). With the flag on, only start and
   the callback answer `503 {message, code: "GOOGLE_SHEETS_UNAVAILABLE"}` when `GOOGLE_SHEETS_REDIRECT_URI`, `HELIO_APP_URL` or the Google client
   id/secret is unset; disconnect always works; status works whenever the flag is on. No response carries a token."
   Keep the existing HEL-2216 sub-bullet as is.
2. **`docs/feature-flags.md` "Add a flag" step 4.** Say what the key actually does, in plain words. For example:
   "A flag tied to a connector brand also needs `feature: "<name>"` on that brand's entry in `frontend/src/features/sources/ui/brandForms.ts`:
   the Add source picker then hides that brand's tile (and so its form) for a user the flag is off for, including in the fallback list shown
   before the server's list loads. Any other component of the feature (Sheets' grant panel, for example) needs its own `useFeature("<name>")`
   check."
3. Re-run `format:check` after both edits.

### Critical Path

These are the last steps before delivery. Both are one-paragraph doc edits, with no code or test impact. After them, a docs-only re-check (diff
stat, the doc gates, a read of the two sentences) is enough. No backend, jest or e2e re-run is needed. Recommendation for the human: none needed
beyond letting the lane make the two edits. The code has passed every gate (evaluation-3.md).
