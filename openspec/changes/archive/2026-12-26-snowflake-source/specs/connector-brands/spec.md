## MODIFIED Requirements

### Requirement: Declarative brand entries
The backend SHALL hold a static, ordered list of connector brands. Each brand SHALL declare an `id` (unique, stable,
snake_case), a `displayName`, the source `kind` it creates (a kind in `GET /api/connector-types`), that kind's
`transport`, one or more auth types from the auth-type vocabulary, an icon, an optional default base URL, an optional
`oauthProvider` (the token provider an `oauth2` connector of this brand uses), and a logo-usage record. An icon SHALL
be either a generic icon (a plain icon key) or a third-party logo (an asset key). A brand with a third-party logo SHALL
carry a logo-usage record naming the brand's published usage guidelines (URL) and the date they were checked; a brand
with a generic icon SHALL record that no third-party mark is used. The auth-type vocabulary SHALL include
`service_account` (implemented), used only by the `bigquery` and `gcs` brands, `access_key` (implemented), used
only by the `s3` brand, and `key_pair` (implemented), used only by the `snowflake` brand. The transport vocabulary SHALL include `object_storage`, used only by the `gcs` and `s3`
brands, and `push`, used only by the `webhook` brand.

#### Scenario: The shipped brands are generic
- **WHEN** the brand list is enumerated
- **THEN** it starts with 8 generic brands, one per pre-existing kind (`rest_api`, `csv`, `dataset`, `sql`, `text`,
  `pdf`, `image`, `bigquery`), in that order, each with a generic icon and a "no third-party mark" logo-usage record;
  auth types are `none`, `bearer`, `api_key` for `rest_api`, `basic` for `sql`, `service_account` for `bigquery`, and
  `none` for the other five

#### Scenario: The Google Cloud Storage brand
- **WHEN** the brand list is enumerated
- **THEN** after the 8 generic brands it holds `gcs` ("Google Cloud Storage", kind `gcs`, transport `object_storage`,
  auth types `service_account`, no default base URL), tied to the `gcsSource` flag, whose icon is either Google's mark
  with a checked usage record or a generic icon with a "no third-party mark" record

#### Scenario: The Amazon S3 brand
- **WHEN** the brand list is enumerated
- **THEN** after the `gcs` brand it holds `s3` ("Amazon S3", kind `s3`, transport `object_storage`, auth types
  `access_key`, no default base URL), tied to the `s3Source` flag, with a generic icon and a "no third-party mark"
  record (AWS's trademark guidelines require written permission for its logos and product icons)

#### Scenario: The incoming webhook brand
- **WHEN** the brand list is enumerated
- **THEN** after the `s3` brand it holds `webhook` ("Incoming webhook", kind `webhook`, transport `push`, auth types
  `none`, no default base URL), tied to the `webhookSource` flag, with a generic icon and a "no third-party mark" record

#### Scenario: The Snowflake brand
- **WHEN** the brand list is enumerated
- **THEN** after the `webhook` brand it holds `snowflake` ("Snowflake", kind `snowflake`, transport `http`, auth types
  `key_pair`, no default base URL), tied to the `snowflakeSource` flag, with a generic icon and a "no third-party mark" record

#### Scenario: The Google Sheets brand
- **WHEN** the brand list is enumerated
- **THEN** after the `snowflake` brand it holds `google_sheets` ("Google Sheets", kind `rest_api`, transport `http`, auth
  types `oauth2`, `oauthProvider` `google_sheets`, default base URL `https://sheets.googleapis.com/v4`), whose icon is
  either the official logo with a checked usage record or a generic icon

#### Scenario: A logo without a usage check is rejected
- **WHEN** a brand declares a third-party logo with no checked usage record
- **THEN** the registry invariant test fails

#### Scenario: Every brand names a real kind with the matching transport
- **WHEN** each brand's `kind` is looked up in the connector-types registry
- **THEN** the kind exists and the brand's `transport` equals that kind's `transport`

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
- **WHEN** an authenticated client whose tier has `googleSheets`, `gcsSource`, `s3Source`, `webhookSource` and
  `snowflakeSource` off sends `GET /api/connector-brands`
- **THEN** the response is `200` and has no element with id `google_sheets`, `gcs`, `s3`, `webhook` or `snowflake`

#### Scenario: Unauthenticated request is rejected
- **WHEN** a client sends `GET /api/connector-brands` without a valid session or token
- **THEN** the response is `401`

