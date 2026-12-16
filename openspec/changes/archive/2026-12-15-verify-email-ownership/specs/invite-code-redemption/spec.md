## ADDED Requirements

### Requirement: An unverified user cannot redeem a code
`POST /api/beta-access/redeem` from a `free` user whose address is not verified SHALL respond `403` with `{message, code:
"EMAIL_UNVERIFIED"}` whether or not the code is valid, and SHALL leave the code unredeemed and the tier unchanged.

#### Scenario: Unverified redeemer
- **WHEN** an unverified `free` user submits a valid code issued to them
- **THEN** the response is `403 EMAIL_UNVERIFIED` and the code's `redeemed_at` stays NULL
- **AND** after verifying, the same code redeems

## MODIFIED Requirements

### Requirement: Redeeming a valid code upgrades tier to beta atomically
The system SHALL expose an authenticated `POST /api/beta-access/redeem` endpoint accepting `{ "code": string }`.
For a `free`-tier caller with a verified email address submitting an unredeemed code intended for them, the system SHALL, in a single database
transaction, mark the code redeemed and set the caller's tier to `beta`, then return the updated user object
(including the new tier). Concurrent redemption attempts of the same code SHALL result in at most one success.
A caller whose tier is not `free` SHALL be rejected with `409` before any code is consumed, and the tier update
SHALL be guarded so it can never downgrade a `beta` or `owner` account.

#### Scenario: Valid code upgrades the caller immediately
- **WHEN** a verified `free` user redeems a valid unredeemed code issued for them
- **THEN** the response returns the user object with `tier = beta`
- **AND** the code's `redeemed_at` is set and the tier change is visible to the very next request

#### Scenario: Concurrent redemption consumes the code once
- **WHEN** two requests race to redeem the same code
- **THEN** at most one succeeds and the other receives the invalid-or-used rejection
