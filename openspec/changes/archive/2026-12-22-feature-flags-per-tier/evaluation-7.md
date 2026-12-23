## Evaluation Report — Cycle 3, docs re-check of b7c59a91e (evaluation-7.md)

Reviewed HEAD: `b7c59a91e222d0e928acb2d541a86b19d000d7d4`. `git diff --stat f3a0a060c..HEAD`: only `.claude/skills/helio-api-contract/SKILL.md`,
`.claude/skills/helio-env-vars/SKILL.md`, `helio-mcp/docs/google-sheets-tool.md` and `evaluation-6.md`. There is no code change, so the
code gates from cycle 3 (evaluation-3.md) still stand. For this round I re-ran `format:check` and `check:repo-integrity`.

### Phase 1: Spec Review — PASS

I checked every cell of the new branch table (contract `SKILL.md:68-75`) against the code myself. Sources:
- `GoogleSheetsOAuthRoutes.scala:34-60` (`whenSheetsOn`, start, status, disconnect) and the callback at `:96-113` (`case _ => Unavailable` is `:112`);
- `GoogleSheetsGrantService.available = config.isDefined`;
- `GoogleSheetsWiring.config`, which needs the redirect URI, the client id/secret and `appOrigin`;
- `FeatureFlagWiring.scala:13`, where `SheetsSetting` is the redirect URI plus the client id/secret;
- `Main.scala:128-136` (`requireEnv` logs, terminates and throws).

| Row | Start | Status | Callback | Verdict |
| --- | --- | --- | --- | --- |
| client id/secret missing | does not boot (`requireEnv`) | n/a | n/a | correct |
| redirect URI missing (flag off for all) | 403 FEATURE_OFF (`whenSheetsOn` first) | 403 FEATURE_OFF | fixed 503 (`config` None, so `available` is false, `:112`) | correct |
| HELIO_APP_URL missing, flag on | 503 (`appOrigin.isEmpty`; a PAT gets SESSION_REQUIRED first, covered in the start bullet) | 200 | fixed 503, no redirect, no state | correct |
| HELIO_APP_URL missing, flag off | 403 | 403 | fixed 503 (`appOrigin` is None, so the gate is never reached) | correct |
| all set, flag off for signed-in user | 403 | 403 | 302 `unavailable`; `featureGate.isOn` false before `parameters`/`service.complete`, so no state read | correct |
| all set, flag on | 200 `{authorizationUrl}`, session only | 200 | normal 302 with the `service.complete` status | correct |

Disconnect is ungated and always 204 (`disconnectRoute`). The lead sentence says so instead of using a column; that is correct.

`helio-env-vars/SKILL.md:34` now agrees with the table:
- with the redirect URI unset, start and status answer 403 FEATURE_OFF and the callback a fixed 503;
- the client id/secret are `requireEnv`;
- "boots as before" is gone.

`helio-mcp/docs/google-sheets-tool.md:9-15` is correct:
- the impossible case ("flag on but the Google setup is missing") is gone;
- the only flag-on, not-ready case left is HELIO_APP_URL, and with the flag on a source create is allowed;
- `NO_GRANT_NOTE` (`googleSheetsSource.ts:40-43`) does mention "not available yet".

**Contract `SKILL.md:78` (left as-is).** The line reads "Always a `302` … With `HELIO_APP_URL` unset: a fixed `503`, no redirect, no state consumed."

- The sentence is true, but it leaves out one exception: a missing `GOOGLE_SHEETS_REDIRECT_URI` also gives the fixed 503.
- I judge this **non-blocking**, for three reasons:
  1. The lead sentence (`:66`) names the table as the one place that gives the per-route answer.
  2. The HEL-2216 sub-bullet two lines up (`:76`) says exactly "with no `HELIO_APP_URL` or no `GOOGLE_SHEETS_REDIRECT_URI` it stays the fixed `503` (see the table above)".
  3. No real browser can reach the omitted case. Without a redirect URI, start answers 403 and no consent URL is ever minted, so Google never redirects to the callback.
- Nothing on the page contradicts the table.

Re-grep: I searched every `.md` in `git diff --name-only 81bce1272..HEAD` outside `openspec/changes/**` for `503|unavailable|boots as before|flag on but|not available yet`. The Sheets hits were:
- contract `:66-78`;
- env-vars `:34`;
- `docs/feature-flags.md:38-41` and `:56-57`;
- connectors `README.md:186-187` and `:217`;
- MCP doc `:13`.

All agree with the table. The two notes below are about `docs/feature-flags.md`:
- `:40` says "the flag stays on". It means the flag is not forced off by readiness, and that is what the code does.
- `README.md:217` is about the token provider's `Unavailable` and is not about route answers.

There are no hits for "boots as before" or "flag on but". All other hits are rows that have nothing to do with Sheets.

Every non-retired CONSTRAINT holds. There is no code, schema or migration change.

### Phase 2: Code Review — PASS

This round changes documentation only. Gates, run fresh in the worktree:
- `nice -n 19 npm run format:check`: exit 0 ("All matched files use Prettier code style!").
- `nice -n 19 npm run check:repo-integrity`: exit 0.

Gate output is kept in `/home/matt/Development/helio/.concertino/scratch/HEL-2216/eval7/`.

### Phase 3: UI Review — N/A

This round touches no `frontend/**`, routes, `schemas/**` or `openspec/specs/**`. The UI review in evaluation-3.md stands.

### Overall: PASS

### Change Requests

none

### Non-blocking Suggestions

- Contract `SKILL.md:78`: make the last sentence of the callback bullet complete, using the wording of the code's `case _ => Unavailable` branch. Replace "With `HELIO_APP_URL` unset: a fixed `503`, no redirect, no state consumed." with "With `HELIO_APP_URL` or `GOOGLE_SHEETS_REDIRECT_URI` unset: a fixed `503 GOOGLE_SHEETS_UNAVAILABLE`, no redirect, no state consumed (see the table)."
- Table row 1 ("client id/secret missing"): the lead's "Disconnect always works" does not hold when the backend does not boot. This is trivially implied, so no change is needed.
