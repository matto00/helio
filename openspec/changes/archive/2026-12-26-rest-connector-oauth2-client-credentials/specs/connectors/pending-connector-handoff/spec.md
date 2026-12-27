## MODIFIED Requirements

### Requirement: The completion page names the address the credential is for
For a valid completion token, the lookup SHALL return the origin of the address the credential is sent to (scheme, host and port), and
never its user info, path or query. That address is the pending Connector's base URL, except for an `oauth2_client_credentials` Connector, where it is the token URL; for
that type the lookup SHALL also return the origin of the base URL, which gets the access token, as a second field. The completion page SHALL show each returned origin next to the credential field before the credential
is submitted. When the stored base URL does not parse, the lookup SHALL leave the origin out. Every refusal of a lookup SHALL stay
the same single answer, without an origin.

#### Scenario: The page shows the address
- **WHEN** a person opens a valid completion link for a pending Connector with base URL `https://api.example.test:8443/v1?a=b`
- **THEN** the page says that Helio will send the credential to `https://api.example.test:8443`

#### Scenario: A client-credentials Connector has two addresses
- **WHEN** a person opens a valid completion link for a pending client-credentials Connector
- **THEN** the page names the token URL's origin for the client secret and the base URL's origin for the access token

#### Scenario: A refused lookup names no address
- **WHEN** a lookup presents an unknown, expired or used token
- **THEN** the answer is the same refusal as before and names no address
