## MODIFIED Requirements

### Requirement: Auth-type vocabulary with a reserved OAuth slot
The connector layer SHALL declare one auth-type vocabulary: `none`, `bearer`, `api_key`, `basic`, `oauth2`,
`service_account`, `access_key`, `oauth2_client_credentials`, `key_pair` and `oauth2_authorization_code`. Each value
SHALL state whether it is implemented, and every one of them is: `basic` means a SQL source's user and password today,
and `oauth2` is implemented for a Connector with the `google_sheets` provider, and for the `twitch` kind, which holds
its own grant and has no Connector. Declaring the vocabulary SHALL NOT change which auth types `POST /api/connectors`,
`PATCH /api/connectors/:id`, source creation or the REST/SQL drivers accept, nor how a stored connector row's
`config.authType` is read.

#### Scenario: OAuth is declared but not implemented
- **WHEN** the vocabulary is enumerated
- **THEN** it contains `oauth2`, `oauth2_client_credentials` and `oauth2_authorization_code` as separate values, every
  value marked implemented

#### Scenario: Stored connector rows still load unchanged
- **WHEN** a stored `rest_api` connector row written before this change (any of `none`, `bearer`, `api_key`, with or
  without `apiKeyName`, `apiKeyPlacement`, `defaultHeaders`, `implicit`) is read
- **THEN** it reads to the same auth shape it read to before this change
