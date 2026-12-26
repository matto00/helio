## ADDED Requirements

### Requirement: The completion page names the address the credential is for
For a valid completion token, the lookup SHALL return the origin of the pending Connector's base URL (scheme, host and port), and
never its user info, path or query. The completion page SHALL show that origin next to the credential field before the credential
is submitted. When the stored base URL does not parse, the lookup SHALL leave the origin out. Every refusal of a lookup SHALL stay
the same single answer, without an origin.

#### Scenario: The page shows the address
- **WHEN** a person opens a valid completion link for a pending Connector with base URL `https://api.example.test:8443/v1?a=b`
- **THEN** the page says that Helio will send the credential to `https://api.example.test:8443`

#### Scenario: A refused lookup names no address
- **WHEN** a lookup presents an unknown, expired or used token
- **THEN** the answer is the same refusal as before and names no address
