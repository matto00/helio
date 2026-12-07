## MODIFIED Requirements

### Requirement: Pools never share a connection across sources or credentials
A pool SHALL belong to exactly one saved source (by source id and owner) and to exactly one connection fingerprint (dialect, host, port, database, user, password and TLS mode). Two different sources SHALL never receive a connection from the same pool, even when their connection configs are identical. When a source's connection fingerprint differs from the fingerprint its existing pool was created for, the existing pool SHALL be closed (with all its idle connections) before the read proceeds on a new pool. The fingerprint SHALL NOT expose the password in any log line, pool name or error message.

#### Scenario: Two sources with identical configs get separate connections
- **WHEN** two saved sources with byte-identical connection configs are each read once
- **THEN** each read runs on its own physical connection and neither connection is ever handed to the other source

#### Scenario: Credential change closes the old pool
- **WHEN** a saved source is read, its stored password changes, and it is read again
- **THEN** the second read does not reuse the first read's connection and the first connection is closed

#### Scenario: TLS mode change closes the old pool
- **WHEN** a saved source is read, its stored `tlsMode` changes, and it is read again
- **THEN** the second read does not reuse the first read's connection and the first connection is closed
