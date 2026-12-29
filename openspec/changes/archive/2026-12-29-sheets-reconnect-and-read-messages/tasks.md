## 0. Red first

- [x] 0.1 Write the assertions of 3.1 and 4.1 to 4.3 that fail today, run them, commit the runners' raw output as `red-run/backend.txt` and `red-run/frontend.txt` before any implementation. If a gap does not reproduce, stop and report

## 1. Backend

- [x] 1.1 `GoogleSheetsMessages`: the new place, the four texts of design D1, `isMessage`; `RestRowShape` uses `headerCellsRepeat`
- [x] 1.2 The mark keeps the last status; `RestSignInRepeat` maps `400`, `403`, `404` of an `oauth2` read (design D3)
- [x] 1.3 `ConnectorTokenSource.refused` and the Sheets implementation behind the gate: one refresh, only for the token still stored, never changing the answer (6.2 then took the wait out); the log lines of design D3
- [x] 1.4 `GET /api/google-sheets/oauth` while the flag is off (design D6's table); the route comments say which routes are gated
- [x] 1.5 `start` sends `prompt=select_account consent` (design D3a)

## 2. Frontend

- [x] 2.1 Shared `GrantConnectionNotice` with a provider description; Twitch moved onto it, no behaviour change
- [x] 2.2 The Sheets description and its place in `SourceDetailPanel`; `sourceReadFailures` carries the status and the reads that work (design D4)
- [x] 2.3 `sourcePage` return record and toast for Sheets
- [x] 2.4 `ConnectedAccountsSection` with a row per provider; Twitch and Sheets (design D5)

## 3. Backend tests

- [x] 3.1 `GoogleSheetsMessagesSpec`, `GoogleSheetsReadMessageSpec`, `FeatureFlagSheetsRoutesSpec`, `GoogleSheetsOAuthStartSpec` as in design D7; a refresh that never answers still leaves the read at `Reconnect` (the 3 s bound is injectable); the captured log lines, the connection test included; other specs moved without weakening the redaction proof
- [x] 3.2 Mutations recorded in `mutations.md`, each turning a named test red: a text with a sheet name in it added to `GoogleSheetsMessages`; one text dropped from the set; the `403` mapping removed; the column name put back; the status route gated again; the start route ungated; the check after a `401` removed; the scopes put back into the flag-off status; the reply put into the new log line

## 4. Frontend tests

- [x] 4.1 The Sheets notice: every row of the design D4 table, the read-failed row appearing and going away, no button while off, the record saved
- [x] 4.2 Settings: Sheets only, Twitch only, both, neither, one failed, a `403` status; disconnect with the flag off
- [x] 4.3 Return landing on the source's page, for a success and a refusal

## 5. Docs and gates

- [x] 5.1 `GOOGLE-SHEETS.md`, `docs/feature-flags.md` ("What off means" and the `403` symptom), `.claude/skills/helio-api-contract/SKILL.md` (table, texts, statuses), `frontend/src/features/settings/README.md`; old-text fixtures in the frontend and helio-mcp tests, and helio-mcp texts that send people to Add source to connect
- [x] 5.2 Gates once per code version through `gate-run.sh`: changed specs, Scala quality, lint, typecheck, format, test rules, OpenSpec hygiene, touched jest suites; once, HEL-2283's browser spec and `hel1774-modal-scroll-settings`; one full backend suite in shards on the final code

## 6. Before landing (driver, 2026-12-29)

- [x] 6.1 Merge origin/main; `npm ci` where a lockfile changed
- [x] 6.2 Red first (`red-run/check-burst.txt`): many reads refused with `401` at once start one refresh, and a refresh that never answers delays neither those reads nor another source's read that needs the same permit. Then: one check in flight per user, no wait, the wait parameter and its tests gone (design D3)
- [x] 6.3 Reconnect only after a text that says to reconnect (design D4): the notice, `sourceReadFailures`, the backend assertion that ties the two texts to the page, tests for a wrong tab, a deleted sheet, a repeated header
- [x] 6.4 Docs that mention the wait or the `422` rule; the affected gates and one full backend suite on the merged code

## Standing Constraints

- [C1] Google is never called and no real credential is used: fakes only, every fake server on loopback port 0. The live service was not tested, and the PR says so.
- [C2] No migration, no feature-flag change, no production setting. With the flag off only the status answer and disconnecting work.
- [C3] Red first: the failing run is committed as raw `.txt` before the implementation; guards are proven by a mutation.
- [C4] Local only: no push, no PR, no CI run and no merge until the driver gives the slot.
- [C5] A registered text is matched whole and holds nothing from Google's reply, no token, no sheet or column name and no address.
- [C6] Twitch's behaviour and texts do not change: its existing expectations are not edited to make the refactor pass.
