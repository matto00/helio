## ADDED Requirements

### Requirement: MFA management requires a session
The authenticated MFA routes (`GET /api/auth/mfa`, `POST /api/auth/mfa/enroll`, `POST /api/auth/mfa/enroll/confirm`,
`POST /api/auth/mfa/backup-codes/regenerate`, `POST /api/auth/mfa/disable`) SHALL require a session. A caller
authenticated with a Personal Access Token (scoped or not) SHALL receive `403 Forbidden` with an `ErrorResponse` body,
decided from the credential type alone, before any MFA data is read and before the request body is parsed. Such a
request SHALL change nothing: no `user_mfa` or `mfa_backup_codes` row is created, updated or deleted, no TOTP step is
recorded, no backup code is consumed, and no audit event is written. A session caller's behaviour on these routes is
unchanged. The public `POST /api/auth/mfa/verify` route is not affected.

#### Scenario: PAT caller disables MFA
- **WHEN** a user with MFA enabled calls `POST /api/auth/mfa/disable` with a PAT and a valid current TOTP code
- **THEN** the response is `403 Forbidden`, MFA stays enabled, the TOTP step is not advanced, and no
  `auth.mfa.disable` audit event is written

#### Scenario: PAT caller regenerates backup codes
- **WHEN** a user with MFA enabled calls `POST /api/auth/mfa/backup-codes/regenerate` with a PAT and an unused backup
  code
- **THEN** the response is `403 Forbidden`, that backup code is still unused, the existing codes are unchanged, and no
  audit event is written

#### Scenario: PAT caller starts or confirms enrollment
- **WHEN** a user calls `POST /api/auth/mfa/enroll` or `POST /api/auth/mfa/enroll/confirm` with a PAT
- **THEN** the response is `403 Forbidden` and the user's `user_mfa` row is exactly as before (absent stays absent, a
  pending secret is not replaced or confirmed)

#### Scenario: PAT caller reads MFA status
- **WHEN** a user calls `GET /api/auth/mfa` with a PAT
- **THEN** the response is `403 Forbidden` with no enrollment state in the body

#### Scenario: PAT caller sends a malformed body
- **WHEN** a PAT caller posts a body that is not valid JSON for the route to `enroll/confirm`, `backup-codes/regenerate`
  or `disable`
- **THEN** the response is `403 Forbidden`, not `400`

#### Scenario: Session caller is unchanged
- **WHEN** a session caller uses any of the five routes
- **THEN** each answers exactly as before this change (status, enroll, confirm, regenerate, disable, including their
  `401`/`409` failure answers)
