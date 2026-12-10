## ADDED Requirements

### Requirement: The source list flags an insecure SQL source

The `/sources` list SHALL show a warning badge on the row of every SQL source whose `tlsMode` is `insecure`. The
badge SHALL use the same warning-badge treatment as the list's paged-read early-stop badge (icon plus text, never
colour alone, the warning colour token) and SHALL have the accessible name "TLS verification is off: this database's
password and data can be read or changed in transit." A SQL source whose `tlsMode` is `verify` or absent, and every
non-SQL source, SHALL show no such badge. The list SHALL read only the source's `tlsMode` for this and SHALL NOT
render any credential field.

#### Scenario: Grandfathered insecure source is flagged in the list

- **WHEN** the owner opens `/sources` and one of their SQL sources has `tlsMode: "insecure"`
- **THEN** that source's row shows the badge, exposed with the TLS warning sentence as its accessible name

#### Scenario: Verify source is not flagged

- **WHEN** a SQL source has `tlsMode: "verify"`, or no stored `tlsMode`
- **THEN** its row shows no TLS badge

#### Scenario: Non-SQL source is not flagged

- **WHEN** the list shows a REST, CSV or dataset source
- **THEN** its row shows no TLS badge
