## ADDED Requirements

### Requirement: Client-credentials Connectors guard their update and rotation
For a Connector whose auth type is `oauth2_client_credentials`, the update operation SHALL refuse a change to its sign-in settings or to the origin of its base URL, and the credential rotation operation SHALL additionally accept new sign-in
settings, applied atomically with the new secret. It MUST name the token URL the secret is for, by new sign-in settings or by the expected token URL, as it names the base URL. For every other auth type the rotation operation MUST refuse those two fields with `400`. See `rest-oauth2-client-credentials`.

#### Scenario: Rotation of another auth type refuses the extra fields
- **WHEN** an owner sends sign-in settings or an expected token URL to the rotation operation of a `bearer` Connector
- **THEN** the answer is `400` and nothing changes

#### Scenario: Rotation with only a new secret
- **WHEN** an owner sends a new secret with the expected base URL and the expected token URL, both still the stored ones
- **THEN** the secret is replaced and the settings and base URL stay as they were

#### Scenario: The secret must name both addresses
- **WHEN** a rotation of a client-credentials Connector leaves out both ways to name the base URL, or both ways to name the token URL
- **THEN** the answer is `400` and nothing changes

#### Scenario: An address changed meanwhile
- **WHEN** the expected base URL or the expected token URL is no longer the stored one
- **THEN** the answer is `409` and nothing changes

#### Scenario: An access token cannot move either address
- **WHEN** a request made with a personal access token names a base URL or a token URL on another origin than the stored one
- **THEN** the answer is `403` and nothing changes
