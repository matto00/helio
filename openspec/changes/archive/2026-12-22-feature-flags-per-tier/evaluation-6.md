## Evaluation Report — Docs re-check after final-gate round 2 (evaluation-6.md)

Reviewed HEAD `f3a0a060c25dfa2d7d3ae5bd7ffa8818c5d31d8b`.

**Diff since `8fee006af`:**
- `.claude/skills/helio-env-vars/SKILL.md`: the `GOOGLE_SHEETS_REDIRECT_URI` row.
- `backend/src/main/scala/com/helio/app/Main.scala:307`: one comment line. The diff confirms it is comment-only; the code line below it is
  unchanged, so no compile is needed.
- `backend/src/main/scala/com/helio/domain/connectors/README.md:186`.
- `skeptic-final-2.md`.

The code verdict of evaluation-3.md stands. Gates (fresh, `.concertino/scratch/HEL-2216/eval6/`): `format:check`, `check:scala-quality` and
`check:repo-integrity` pass.

### The code the docs describe

Statements below were checked against `GoogleSheetsOAuthRoutes`, `GoogleSheetsWiring`, `GoogleSheetsGrantService` and `FeatureFlagWiring`, as asked.

- **Start and status** run `whenSheetsOn` first, so `403 FEATURE_OFF` whenever the flag is off for the caller. With the flag on, start answers
  `503 GOOGLE_SHEETS_UNAVAILABLE` when `appOrigin` is empty or `service.start` answers `Left` (that is, `config` is `None`).
- **The callback** (`GoogleSheetsOAuthRoutes.scala:96-113`) is `appOrigin match { case Some(origin) if service.available => ...; case _ =>
  Unavailable }`. `service.available` is `config.isDefined` (`GoogleSheetsGrantService.scala:33`), and `GoogleSheetsWiring.config` needs the redirect
  URI, the client id, the client secret and `HELIO_APP_URL`. So the callback answers the fixed **`503` whenever any of those four is missing,
  whatever the flag says**. It redirects (`unavailable` for a signed-in user with the flag off, `signed_out` for a signed-out one) only when all four are set.
- **Readiness** (`FeatureFlagWiring.SheetsSetting`): a missing redirect URI or client id/secret turns the flag off for every tier.
- **Boot:** `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` are `requireEnv` (`Main.scala:135-136`). Without them the backend does not boot, so
  only the redirect URI and `HELIO_APP_URL` can really be missing on a running backend.

### Phase 1: Spec Review — FAIL

1. **The new `GOOGLE_SHEETS_REDIRECT_URI` row in `helio-env-vars/SKILL.md:34` is wrong about the callback, in exactly the case the row is about.**
   - It says that with the variable unset "the callback redirects with `googleSheets=unavailable` (a fixed `503` only when `HELIO_APP_URL` is
     unset)". With the variable unset, `service.available` is false, so the callback answers the fixed `503` and does not redirect.
   - It then says "`503 GOOGLE_SHEETS_UNAVAILABLE` occurs only when the flag is on and `HELIO_APP_URL` is missing". That is false twice: the
     callback answers `503` with the redirect URI unset (flag necessarily off), and with `HELIO_APP_URL` unset whatever the flag says.
   - The row's other new statements are correct: start and status answer `403 FEATURE_OFF` while unset (readiness turns the flag off), and the
     console steps now point at `docs/feature-flags.md`.
2. **`helio-api-contract/SKILL.md:66`, which I passed in evaluation-5.md, has the same gap. I missed it then.** It says that while the flag is off
   "the callback redirects `googleSheets=unavailable` (a fixed `503` with no `HELIO_APP_URL`)". That is true when the flag is off by the config
   object or the override and the setup is complete, which is production today. It is not true when the flag is off because the redirect URI is
   missing: the callback then answers `503`. One clause fixes it.
3. **`helio-mcp/docs/google-sheets-tool.md:13` is not accurate.** It says "Where the flag is on but the Google setup is missing, Connect answers
   'Google Sheets is not available yet', the note says so, and the tool still creates the source." Since HEL-2216, a missing Google setting (the
   redirect URI, or the client id/secret) turns the flag off (readiness), so the tool gets `403 FEATURE_OFF` and creates nothing, which is the
   previous sentence's case. The "not available yet" case is the flag on with `HELIO_APP_URL` missing, and `HELIO_APP_URL` is not Google setup.
   This is the same pre-flag claim the round-2 sweep was removing.

`README.md:186` is accurate enough for its purpose: off in production by the flag, the brand left out, the routes `403`, and "not available yet"
with the flag on and `HELIO_APP_URL` unset. "The Sheets routes answer `403`" glosses over disconnect (`204`) and the callback (a redirect in
production); that is a non-blocking note. The `Main.scala:307` comment is right for start and status.

### Phase 2: Code Review — PASS (comment-only code change; evaluation-3.md stands)

### Phase 3: UI Review — PASS (no UI file in this diff)

### Overall: FAIL

### Change Requests

1. **`.claude/skills/helio-env-vars/SKILL.md:34`.** Replace the clause from "unset (or with the Google client id/secret missing) ..." through
   "... occurs only when the flag is on and `HELIO_APP_URL` is missing." with, for example:
   "Unset, the `googleSheets` flag resolves off for every tier: `POST /api/google-sheets/oauth/start` and status answer `403 FEATURE_OFF`, the
   callback answers the fixed `503 GOOGLE_SHEETS_UNAVAILABLE` (it redirects only when this variable, the Google client id/secret and
   `HELIO_APP_URL` are all set), and the backend boots as before. With the flag on, `503 GOOGLE_SHEETS_UNAVAILABLE` from start means
   `HELIO_APP_URL` is missing."
2. **`.claude/skills/helio-api-contract/SKILL.md:66`.** Change "the callback redirects `googleSheets=unavailable` (a fixed `503` with no
   `HELIO_APP_URL`)" to "the callback redirects `googleSheets=unavailable` (a fixed `503` instead when `HELIO_APP_URL`, the redirect URI or the
   Google client id/secret is unset)".
3. **`helio-mcp/docs/google-sheets-tool.md:13`.** Change "Where the flag is on but the Google setup is missing" to "Where the flag is on but the
   server's `HELIO_APP_URL` is missing (a missing Google setting turns the flag off, which is the `FEATURE_OFF` case above)".
4. Run `format:check`. Use `git grep -n "not available yet\|GOOGLE_SHEETS_UNAVAILABLE"` over `docs`, `.claude/skills`, `helio-mcp/docs` and
   `backend/src/main/scala/com/helio/domain/connectors/README.md`, and read each hit against the facts in "The code the docs describe" above.

### Non-blocking Suggestions

- **`helio-env-vars` row, pre-existing.** "(or with the Google client id/secret missing) ... the backend boots as before" is not reachable:
  `GOOGLE_CLIENT_ID`/`GOOGLE_CLIENT_SECRET` are `requireEnv` in `Main.scala:135-136`. Dropping that parenthesis in CR 1 also removes this.
- **`README.md:186`.** "the Sheets routes answer `403 FEATURE_OFF`" could read "start, status and the Sheets creates answer `403 FEATURE_OFF`".

### Critical Path

These are three one-sentence doc edits and a re-grep. No code, tests or e2e are affected; the code passed every gate in evaluation-3.md.

Recommendation for the human: this round was the last driver-approved one. The defects are factual errors in reference docs, not in shipped
behaviour, and none of them is visible in production (where every setting is present and only the config-object flag decides). If no further
round is approved, the alternative is to merge with these three edits recorded as a MINOR docs follow-up. That is an owner/driver call, not
mine.
