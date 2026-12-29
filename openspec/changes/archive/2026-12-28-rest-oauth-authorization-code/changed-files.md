# Changed files (against 6240aa146)

## Backend, main
- `backend/src/main/resources/db/migration/V177__add_connector_oauth_sign_in.sql` — states and grants, forced RLS, explicit grants
- `backend/src/main/scala/com/helio/api/ApiRoutes.scala` — `connectorSignIn` settings parameter
- `backend/src/main/scala/com/helio/api/ApiRoutesServiceWiring.scala` — builds the sign-in wiring and passes it on
- `backend/src/main/scala/com/helio/api/ApiRoutesTree.scala` — mounts the callback and the sign-in routes
- `backend/src/main/scala/com/helio/api/ConnectorSignInWiring.scala` — `HELIO_API_URL`, redirect address, service and routes
- `backend/src/main/scala/com/helio/api/protocols/sources/ConnectorEntityProtocol.scala` — `signIn`, `needsSignIn`, new request and response fields
- `backend/src/main/scala/com/helio/api/routes/ServiceResponse.scala` — a not-set-up refusal answers 503
- `backend/src/main/scala/com/helio/api/routes/sources/ConnectorCompletionRoutes.scala` — pending create and lookup for the new type
- `backend/src/main/scala/com/helio/api/routes/sources/ConnectorEntityRoutes.scala` — adds `signIn` to responses, one grant query per list
- `backend/src/main/scala/com/helio/api/routes/sources/ConnectorSignInRoutes.scala` — redirect address, start, callback, disconnect
- `backend/src/main/scala/com/helio/app/Main.scala` — gives the driver its sign-in token source
- `backend/src/main/scala/com/helio/domain/connectors/{AuthorizationCodeRules,AuthorizationCodeSettings,AuthorizationCodeTokenSource,SignInBinding,SignInFieldRules,SignInRules,SignInSettings}.scala` — the type, its rules, the binding and the seam
- `backend/src/main/scala/com/helio/domain/connectors/{ClientCredentialsRules,ClientCredentialsSettings,ClientCredentialsTokenSource}.scala` — shared validators and the settings trait
- `backend/src/main/scala/com/helio/domain/connectors/{ConnectorAuthShape,ConnectorAuthType,ConnectorBrandRegistry}.scala` — the new auth type
- `backend/src/main/scala/com/helio/domain/connectors/OAuthTokenMessages.scala` — D7's texts
- `backend/src/main/scala/com/helio/domain/connectors/{RestApiConnectorDriver,RestConnectorResolver,RestRequestComposer,RestSignedReads,RestSignIn}.scala` — reads and the 401 rules
- `backend/src/main/scala/com/helio/domain/connectors/{README,TOKEN-URL-SIGN-IN}.md` — the two token-URL types, moved out of the over-limit README
- `backend/src/main/scala/com/helio/infrastructure/email/AppOrigin.scala` — the parser names the setting it is given
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/{OAuthGrantStateStore,OAuthStateValues}.scala` — state and PKCE values shared by both stores
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/{ConnectorOAuthRepository,ConnectorOAuthRemoval}.scala` — states, grants, leases, removal
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/{ConnectorRepository,ConnectorSignInWrites}.scala` — re-key, change to `none` and delete end the sign-in
- `backend/src/main/scala/com/helio/services/auth/AuthRefusal.scala` — `SIGN_IN_UNAVAILABLE`
- `backend/src/main/scala/com/helio/services/oauth/{AuthorizationCodeTokens,ConnectorSignInService,ConnectorSignInStatus,SignInTokenReplies,OAuthTokenClient}.scala` — token source, sign-in, status, exchange and refresh
- `backend/src/main/scala/com/helio/services/sources/SignInConnectorOps.scala` — was `ClientCredentialsConnectorOps`, now over both types
- `backend/src/main/scala/com/helio/services/sources/{ConnectorCompletionService,ConnectorEntityService}.scala` — agent path, create, rotate
- `backend/src/main/scala/com/helio/services/workspace/WorkspaceContextService.scala` — `needsSignIn` per connector

## Backend, test
- `backend/src/test/scala/com/helio/api/{ConnectorSignInApiSpec,ConnectorSignInReadSpec}.scala` — routes, attacks, surfaces, leaks, agent path
- `backend/src/test/scala/com/helio/services/oauth/{AuthorizationCodeTokensSpec,SignInTokenRequestSpec}.scala` — renewal, 401 cases, token requests
- `backend/src/test/scala/com/helio/infrastructure/persistence/V177ConnectorSignInNonSuperuserSpec.scala` — V177 under a role without BYPASSRLS
- `backend/src/test/scala/com/helio/testsupport/{FakeSignInProvider,ConnectorSignInApiHarness}.scala` — fake provider and harness
- `backend/src/test/scala/com/helio/testsupport/{CorsExposeApiBase,ClientCredentialsApiHarness}.scala` — hooks for the harness
- `backend/src/test/scala/com/helio/{testkit/EmptyClusterList,infrastructure/persistence/RlsPolicyGuardSpec,api/http/ExistenceNotLeakedRows}.scala` — guard lists
- `backend/src/test/scala/com/helio/domain/connectors/{ConnectorAuthTypeSpec,ConnectorBrandRegistrySpec}.scala` — the new value in the lists
- `backend/src/test/scala/com/helio/api/protocols/sources/ConnectorSummaryCredentialAbsenceSpec.scala`, `.../api/routes/sources/ConnectorEntityRoutesSpec.scala`, `.../services/workspace/WorkspaceContextServiceConnectorsAndBudgetSpec.scala` — pinned field sets gain `signIn` / `needsSignIn`
- `backend/src/test/scala/com/helio/domain/connectors/SignInBindingSpec.scala` — every part of the binding, each changed alone
- `frontend/src/features/connectors/ui/ConnectorsPage.signIn.test.tsx` — the real page: return text, chip, create to sign-in

## Frontend
- `frontend/src/features/connectors/{authorizationCode,providerRedirect,connectorConfig,connectorBrands}.ts` — form state, https-only redirect, request, fallback brand
- `frontend/src/features/connectors/hooks/{useRedirectAddress,useSignInReturn}.ts` — redirect address and the return status
- `frontend/src/features/connectors/services/{connectorSignInService,connectorCompletionService}.ts` — sign-in routes, lookup fields
- `frontend/src/features/connectors/types/connector.ts` — the type, settings and `signIn`
- `frontend/src/features/connectors/ui/{AuthorizationCodeInputs,RedirectAddressField,ConnectorSignInSection}.tsx` and their CSS — new pieces
- `frontend/src/features/connectors/ui/SignInDestinations.tsx` — was `ClientCredentialsDestinations`, with the two new rows
- `frontend/src/features/connectors/ui/{ConnectorCredentialField,CreateConnectorModal,InlineConnectorSetup,EditConnectorModal,ChangeSignInModal,ConnectorRow,ConnectorsPage,ConnectorCompletionPage}.tsx` — the type in each surface
- `frontend/src/features/sources/oauthGrant/OAuthGrantPanel.tsx` — two optional wording fields
- `frontend/src/features/connectors/ui/{AuthorizationCodeConnector,ConnectorsPage.signInReturn}.test.tsx` — new jest tests
- `frontend/src/features/connectors/ui/{ConnectorsPage,ConnectorsPage.folders}.test.tsx` — rendered inside a router, which the page now needs

## MCP, contract, deploy, docs
- `helio-mcp/src/{helioApi,types}.ts`, `helio-mcp/src/tools/{connectorHandlers,connectorSchema,read,write}.ts` — prepare the type, `needsSignIn`
- `helio-mcp/src/tools/{connectorSignIn,read.buildListConnectorsResult}.test.ts`, `helio-mcp/src/__golden__/*.json` — tests and the new field in the goldens
- `schemas/**`, `shared-test-fixtures/**` — the contract and one client-server fixture
- `.github/workflows/cd-backend.yml`, `infra/deploy-backend.sh` — `HELIO_API_URL` only
- `scripts/e2e-backend.sh` — blanks `HELIO_API_URL`
- `.claude/skills/{helio-api-contract,helio-env-vars}/SKILL.md`, `docs/{secrets-inventory,user-reference-inventory}.md` — documentation

## The grouped paths above, written out
The squash guard does not read `{a,b}` lists. A name without a folder is in the folder of the full path before it.
- `.claude/skills/helio-api-contract/SKILL.md`
- `.claude/skills/helio-env-vars/SKILL.md`
- `docs/secrets-inventory.md`, `user-reference-inventory.md`
- `backend/src/main/scala/com/helio/domain/connectors/AuthorizationCodeRules.scala`, `AuthorizationCodeSettings.scala`, `AuthorizationCodeTokenSource.scala`, `ClientCredentialsRules.scala`, `ClientCredentialsSettings.scala`, `ClientCredentialsTokenSource.scala`, `ConnectorAuthShape.scala`, `ConnectorAuthType.scala`, `ConnectorBrandRegistry.scala`, `README.md`, `RestApiConnectorDriver.scala`, `RestConnectorResolver.scala`, `RestRequestComposer.scala`, `RestSignIn.scala`, `RestSignedReads.scala`, `SignInBinding.scala`, `SignInFieldRules.scala`, `SignInRules.scala`, `SignInSettings.scala`, `TOKEN-URL-SIGN-IN.md`
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/OAuthGrantStateStore.scala`, `OAuthStateValues.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorOAuthRemoval.scala`, `ConnectorOAuthRepository.scala`, `ConnectorRepository.scala`, `ConnectorSignInWrites.scala`
- `backend/src/main/scala/com/helio/services/oauth/AuthorizationCodeTokens.scala`, `ConnectorSignInService.scala`, `ConnectorSignInStatus.scala`, `OAuthTokenClient.scala`, `SignInTokenReplies.scala`
- `backend/src/main/scala/com/helio/services/sources/ConnectorCompletionService.scala`, `ConnectorEntityService.scala`
- `backend/src/test/scala/com/helio/api/ConnectorSignInApiSpec.scala`, `ConnectorSignInReadSpec.scala`
- `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRows.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/ConnectorEntityRoutesSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorAuthTypeSpec.scala`, `ConnectorBrandRegistrySpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala`
- `backend/src/test/scala/com/helio/services/oauth/AuthorizationCodeTokensSpec.scala`, `SignInTokenRequestSpec.scala`
- `backend/src/test/scala/com/helio/services/workspace/WorkspaceContextServiceConnectorsAndBudgetSpec.scala`
- `backend/src/test/scala/com/helio/testkit/EmptyClusterList.scala`
- `backend/src/test/scala/com/helio/testsupport/ClientCredentialsApiHarness.scala`, `ConnectorSignInApiHarness.scala`, `CorsExposeApiBase.scala`, `FakeSignInProvider.scala`
- `frontend/src/features/connectors/authorizationCode.ts`, `connectorBrands.ts`, `connectorConfig.ts`, `providerRedirect.ts`
- `frontend/src/features/connectors/hooks/useRedirectAddress.ts`, `useSignInReturn.ts`
- `frontend/src/features/connectors/services/connectorCompletionService.ts`, `connectorSignInService.ts`
- `frontend/src/features/connectors/ui/AuthorizationCodeConnector.test.tsx`, `AuthorizationCodeInputs.tsx`, `ChangeSignInModal.tsx`, `ClientCredentialsDestinations.tsx`, `ConnectorCompletionPage.tsx`, `ConnectorCredentialField.css`, `ConnectorCredentialField.tsx`, `ConnectorRow.tsx`, `ConnectorSignInSection.css`, `ConnectorSignInSection.tsx`, `ConnectorsPage.folders.test.tsx`, `ConnectorsPage.signInReturn.test.tsx`, `ConnectorsPage.test.tsx`, `ConnectorsPage.tsx`, `CreateConnectorModal.tsx`, `EditConnectorModal.tsx`, `InlineConnectorSetup.tsx`, `RedirectAddressField.css`, `RedirectAddressField.tsx`
- `helio-mcp/src/__golden__/workspaceContext.concise.json`, `workspaceContext.full.json`
- `helio-mcp/src/helioApi.ts`, `types.ts`
- `helio-mcp/src/tools/connectorHandlers.ts`, `connectorSchema.ts`, `connectorSignIn.test.ts`, `read.buildListConnectorsResult.test.ts`, `read.ts`, `write.ts`
- `schemas/auth/auth-error-response.schema.json`
- `schemas/sources/connector-brand-response.schema.json`, `create-pending-connector-request.schema.json`, `pending-connector-auth-shape-response.schema.json`
- `schemas/workspace/workspace-context.schema.json`
- `shared-test-fixtures/connector-brands/brands.json`
- `shared-test-fixtures/connectors/authorization-code.json`
- `shared-test-fixtures/feature-flags/brands-off.json`
