## MODIFIED Requirements

### Requirement: GET /api/connector-brands returns the brands
The backend SHALL expose `GET /api/connector-brands` in the authenticated route tree, returning a JSON array, one
element per brand in list order, each `{id, displayName, kind, transport, authTypes, icon: {type, key},
defaultBaseUrl?, oauthProvider?}` where `icon.type` is `generic` or `logo`. The logo-usage record SHALL NOT be on the
wire. A brand tied to a feature flag SHALL be in the array only when that flag is on for the caller; this route is the
one place the brand list is filtered by flag. An unauthenticated request SHALL get `401`.

#### Scenario: Authenticated client fetches the brands
- **WHEN** an authenticated client sends `GET /api/connector-brands` and every brand's flag is on for the caller
- **THEN** the response is `200` with every registry brand, byte-equal to the shared fixture the frontend tests read

#### Scenario: Flagged brand hidden
- **WHEN** an authenticated client whose tier has `googleSheets` off sends `GET /api/connector-brands`
- **THEN** the response is `200` and has no element with id `google_sheets`

#### Scenario: Unauthenticated request is rejected
- **WHEN** a client sends `GET /api/connector-brands` without a valid session or token
- **THEN** the response is `401`
