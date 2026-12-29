# The auth types that sign in at a token URL

Both are REST only, and each is a type of its own: its client secret IS a stored credential.

## `oauth2_client_credentials` (HEL-595)

`config.clientCredentials` (`tokenUrl`, `clientId`, `scope`, `clientAuth`) says where the secret goes. `services/oauth` fetches the
access token (`OAuthTokenClient`, over `PinnedExchange`) and keeps it in process memory only (`ClientCredentialsTokens`, one
entry per Connector and version of credential row plus settings); `ClientCredentialsTokenSource` is the domain seam. A read
whose cached token the API answers `401` is repeated once (`RestSignInRepeat`). Sign-in failures are the fixed
`OAuthTokenMessages`; nothing of the token URL's reply is shown or logged. The secret goes only where its owner sent it:
`ClientCredentialsRules` validates the shape, and changing the token URL, client id, another sign-in setting or the base
URL's origin takes the secret again (`SignInConnectorOps`, `ConnectorSignInWrites`).

## `oauth2_authorization_code` (HEL-2275)

The Connector's owner signs in at the provider. `config.authorizationCode` adds `authorizationUrl` to the settings above; the
client secret is the stored credential; tokens are `connector-oauth:*` credential rows that `connector_oauth_grants` points at,
read from the database for every read (`AuthorizationCodeTokens`, one renewal at a time under a database lease). `SignInBinding`
ties a state and a grant to the addresses they were made for. The sign-in routes are `ConnectorSignInService`'s; a run by anyone
reads with the OWNER's sign-in.
