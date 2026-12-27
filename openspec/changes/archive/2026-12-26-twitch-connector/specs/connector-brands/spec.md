## MODIFIED Requirements

### Requirement: Declarative brand entries
The backend SHALL hold a static, ordered list of connector brands. Each brand SHALL declare an `id` (unique, stable,
snake_case), a `displayName`, the source `kind` it creates (a kind in `GET /api/connector-types`), that kind's
`transport`, one or more auth types from the auth-type vocabulary, an icon, an optional default base URL, an optional
`oauthProvider` (the token provider an `oauth2` connector of this brand uses), and a logo-usage record. An icon SHALL
be either a generic icon (a plain icon key) or a third-party logo (an asset key). A brand with a third-party logo SHALL
carry a logo-usage record naming the brand's published usage guidelines (URL) and the date they were checked; a brand
with a generic icon SHALL record that no third-party mark is used. The auth-type vocabulary SHALL include
`service_account` (implemented), used only by the `bigquery` and `gcs` brands, and `access_key` (implemented), used
only by the `s3` brand. The transport vocabulary SHALL include `object_storage`, used only by the `gcs` and `s3`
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

#### Scenario: The Google Sheets brand
- **WHEN** the brand list is enumerated
- **THEN** after the `twitch` brand, which follows `webhook`, it holds `google_sheets` ("Google Sheets", kind `rest_api`, transport `http`, auth
  types `oauth2`, `oauthProvider` `google_sheets`, default base URL `https://sheets.googleapis.com/v4`), whose icon is
  either the official logo with a checked usage record or a generic icon

#### Scenario: A logo without a usage check is rejected
- **WHEN** a brand declares a third-party logo with no checked usage record
- **THEN** the registry invariant test fails

#### Scenario: Every brand names a real kind with the matching transport
- **WHEN** each brand's `kind` is looked up in the connector-types registry
- **THEN** the kind exists and the brand's `transport` equals that kind's `transport`

## ADDED Requirements

### Requirement: The Twitch brand is behind its flag
The brand list SHALL hold `twitch` after every other brand whose id is its kind and directly before `google_sheets`: ("Twitch", kind `twitch`, transport `http`, auth types `oauth2`, no default base URL, no
`oauthProvider`), tied to the `twitchSource` flag, with a generic icon and a "no third-party mark" record. Twitch's logo SHALL NOT be used
until its published rules have been checked.

The registry invariant SHALL require an `oauthProvider` and a pinned base URL of an `oauth2`-only brand only when its kind is `rest_api`, the kind that reads through a Connector, and SHALL refuse an `oauthProvider` on a brand of any other kind.

#### Scenario: Invariant
- **WHEN** the brand invariant is checked
- **THEN** the `twitch` entry passes with no `oauthProvider`, and a `rest_api` brand that is `oauth2` with no `oauthProvider` is reported

#### Scenario: Hidden while off
- **WHEN** a client whose tier has `twitchSource` off sends `GET /api/connector-brands`, or opens Add source
- **THEN** there is no Twitch element and no Twitch tile

#### Scenario: Shown while on
- **WHEN** a client whose tier has `twitchSource` on opens Add source
- **THEN** a "Twitch" tile with a generic icon is shown and opens the Twitch form
