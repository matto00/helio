## 0. Red first

- [x] 0.1 Write the route-level spec of 2.1 and the exact-text assertions, run them, commit the runner's raw output as `red-run/backend.txt` before any implementation. If the bug does not reproduce, stop and report

## 1. Backend

- [x] 1.1 `GoogleSheetsMessages` with every text of design D1, `isMessage` (whole texts only) and `isUpstream`
- [x] 1.2 Producers use its constants: `GoogleSheetsConnectorTokenSource`, `GoogleSheetsRequestGuard`, `RestConnectorResolver`, `RestRowShape`; no Sheets read text left as a literal
- [x] 1.3 `SourceReadLimits`: `isLimitError` and `isBusyError` call it (design D5); the file stays under 400 lines
- [x] 1.4 `RestRequestComposer` attaches the sign-in mark for `oauth2`; `RestSignInRepeat`: a refused (`401`) `oauth2` read or test ends in `Reconnect`, after one request (design D3)

## 2. Tests

- [x] 2.1 Route-level spec: each cause and surface of design D6, status, `Retry-After`, `error_log`, a scheduled run, a shared-pipeline editor, the leak checks, and `403` staying generic
- [x] 2.2 `GoogleSheetsMessagesSpec`: texts, statuses, the reflection drift guard, the literal scan, the unregistered texts
- [x] 2.3 Existing specs moved to the new texts; the token-echo cases use `403` for redaction and `401` for the fixed text
- [x] 2.4 Mutations recorded, each turning a named test red: one text dropped from the set, a new unregistered constant, a new interpolated literal in `RestRowShape`, a new plain literal in `GoogleSheetsConnectorTokenSource.message`, the mark not attached for `oauth2`, `isUpstream` removed, the `401` mapping removed

## 3. Docs and gates

- [x] 3.1 `domain/connectors/GOOGLE-SHEETS.md` point 6 (fixed texts, statuses, the `401` rule); the comments that name Twitch as the only service answering `503`, if the line budget allows; `.claude/skills/helio-api-contract/SKILL.md`: the texts and statuses; the old-text fixtures in `GoogleSheetsSourceForm.test.tsx` and helio-mcp `googleSheetsSource.test.ts`
- [x] 3.2 Gates once per code version through `gate-run.sh`: changed specs, Scala quality, lint, typecheck, format, OpenSpec hygiene, the touched jest suites, one full backend suite in shards

## Standing Constraints

- [C1] Google is never called and no real credential is used: fakes only, every fake server on loopback port 0. The live service was not tested, and the PR says so.
- [C2] No migration, no feature-flag change, nothing of HEL-2293.
- [C3] Red first: the failing run is committed as raw `.txt` before the implementation; guards are proven by a mutation.
- [C4] Local only: no push, no PR, no CI run and no merge until the driver gives the slot.
- [C5] A registered text is matched whole and holds nothing from Google's reply, no token, no sheet or column name and no address.
