# Changed files (against fc4b7531a)

## Backend
- `backend/src/main/scala/com/helio/domain/connectors/GoogleSheetsMessages.scala` - the four texts, the new place, registration
- `backend/src/main/scala/com/helio/domain/connectors/RestSignIn.scala` - the mark keeps the last status; status to text; grant check after a `401`; log line
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorTokenSource.scala` - `refused` and the 3 s bound
- `backend/src/main/scala/com/helio/domain/connectors/RestApiConnectorDriver.scala` - passes the token source and the injectable bound
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestComposer.scala` - attaches both marks
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestIssuer.scala` - a connection test can leave the excerpt out of its log line
- `backend/src/main/scala/com/helio/domain/connectors/RestSignedReads.scala` - does so for an `oauth2` Connector
- `backend/src/main/scala/com/helio/domain/connectors/RestRowShape.scala` - repeated header by position; refusal log line
- `backend/src/main/scala/com/helio/services/googlesheets/GoogleSheetsTokenProvider.scala` - refreshes only the still-stored refused token
- `backend/src/main/scala/com/helio/services/googlesheets/GoogleSheetsConnectorTokenSource.scala` - adapts `refused`
- `backend/src/main/scala/com/helio/services/googlesheets/GoogleSheetsTokenWiring.scala` - `refused` behind the flag gate
- `backend/src/main/scala/com/helio/api/routes/googlesheets/GoogleSheetsOAuthRoutes.scala` - status answers while off
- `backend/src/main/scala/com/helio/services/googlesheets/GoogleSheetsGrantService.scala` - `prompt=select_account consent`
- `backend/src/test/scala/...` - new `GoogleSheetsRefusalSpec` and `GoogleSheetsReadFixture` (the harness moved out of
  `GoogleSheetsReadMessageSpec`); extended route, message, start, shape and sum specs; `403` redaction proofs moved to `500`

## Frontend
- `frontend/src/features/sources/oauthGrant/GrantConnectionNotice.tsx` / `.css` - moved from `TwitchConnectionNotice`, takes a provider
- `frontend/src/features/sources/twitch/TwitchConnectionNotice.tsx` - Twitch's description of that provider
- `frontend/src/features/sources/googleSheets/GoogleSheetsConnectionNotice.tsx` - Sheets's, only for a Sheets Connector
- `frontend/src/features/sources/googleSheets/googleSheetsGrantApi.ts`, `useGoogleSheetsGrant.ts` - one grant wiring
- `frontend/src/features/sources/googleSheets/googleSheetsReturnState.ts` - `sourcePage` record and toast
- `frontend/src/features/sources/hooks/sourceReadFailures.ts`, `useSourcePreview.ts`, `ui/EmptySchemaAffordance.tsx` - status and cleared reads
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx` - places the Sheets notice
- `frontend/src/features/settings/ui/ConnectedAccountsSection.tsx`, `ConnectedAccountRow.tsx` (from `TwitchAccountSection`),
  `connectedAccountProviders.ts`, `useConnectedAccount.ts`, `ConnectedAccountsSection.css`, `SettingsPage.tsx` - a row per provider
- Tests: three new suites; `TwitchAccountSection.test.tsx` (import and a Sheets mock only), `SettingsPage.test.tsx`,
  `SourcePagingWarning.test.tsx` (a Connector-list mock), `GoogleSheetsSourceForm.test.tsx` (new text)

## Cycle 2 (evaluation-1)
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx` - both grant notices keyed `grant-<id>`, apart from the Edit settings form
- `frontend/src/features/sources/ui/SourceDetailPanel.test.tsx` - one Edit settings form for a REST source, none once closed
- `frontend/src/features/settings/ui/ConnectedAccountRow.tsx` - each row is a group named after its provider
- `frontend/src/features/settings/ui/ConnectedAccountsSection.test.tsx` - Disconnect is found inside the Google Sheets group

## Section 6 (before landing)
- `backend/.../services/googlesheets/GoogleSheetsTokenProvider.scala` - one check of a refused token in flight per user
- `backend/.../domain/connectors/RestSignIn.scala` - starts the check and answers at once
- `ConnectorTokenSource.scala`, `RestApiConnectorDriver.scala` - the 3 s wait, its constant and its parameter removed
- `GoogleSheetsMessages.scala` - a comment naming the page's use of "reconnect Google Sheets"
- `GoogleSheetsRefusalSpec`, `GoogleSheetsReadFixture`, `GoogleSheetsSourceFlowSpec`, `GoogleSheetsMessagesSpec`, `ConnectionTestFailureSpec`
- `frontend/.../sources/hooks/sourceReadFailures.ts`, `useSourcePreview.ts`, `ui/EmptySchemaAffordance.tsx` - carry the failed
  read's text instead of its status
- `frontend/.../oauthGrant/GrantConnectionNotice.tsx`, `googleSheets/GoogleSheetsConnectionNotice.tsx` (and its test) - Reconnect
  by that text
- `GOOGLE-SHEETS.md`, `.claude/skills/helio-api-contract/SKILL.md`
- No file conflicted in either merge of `origin/main`

## Run 5 (evaluation-4)
- `frontend/src/features/sources/googleSheets/GoogleSheetsConnectionNotice.tsx` - listens for a failed read from the page's mount
- `frontend/src/features/sources/oauthGrant/GrantConnectionNotice.tsx` - takes that failure as its starting value
- `frontend/src/features/sources/googleSheets/GoogleSheetsConnectionNotice.test.tsx` - three tests with the Connector list held
- `backend/src/test/scala/com/helio/services/sources/GoogleSheetsSourceFlowSpec.scala` - 10 s patience

## Full paths of the files named in short form above
- `backend/src/main/scala/com/helio/domain/connectors/GOOGLE-SHEETS.md`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/FeatureFlagSheetsRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsOAuthStartSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsReadFixture.scala`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsReadMessageSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsRefusalSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/GoogleSheetsDriverReadSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/GoogleSheetsMessagesSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/GoogleSheetsShapeAndGuardSpec.scala`
- `frontend/src/features/settings/README.md`
- `frontend/src/features/settings/ui/SettingsPage.test.tsx`
- `frontend/src/features/settings/ui/TwitchAccountSection.test.tsx`
- `frontend/src/features/settings/ui/TwitchAccountSection.tsx` - moved
- `frontend/src/features/settings/ui/TwitchAccountSection.css` - moved
- `frontend/src/features/sources/twitch/TwitchConnectionNotice.css` - moved
- `frontend/src/features/sources/googleSheets/GoogleSheetsSourceForm.test.tsx`
- `frontend/src/features/sources/googleSheets/googleSheetsReturnLanding.test.tsx`
- `frontend/src/features/sources/oauthGrant/GrantConnectionNotice.css`
- `frontend/src/features/sources/ui/EmptySchemaAffordance.tsx`
- `frontend/src/features/sources/ui/SourceDetailPanel.css`
- `frontend/src/features/sources/ui/SourcePagingWarning.test.tsx`
- `helio-mcp/src/tools/googleSheetsSource.test.ts`

## Docs and MCP
- `GOOGLE-SHEETS.md`, `docs/feature-flags.md`, `.claude/skills/helio-api-contract/SKILL.md`, `features/settings/README.md`
- `helio-mcp/src/tools/googleSheetsSource.ts` / `.test.ts` - connect on the source's page
