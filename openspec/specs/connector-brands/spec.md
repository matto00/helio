# connector-brands Specification

## Purpose
Declarative connector brands: a thin, config-only layer that puts a name, auth types and an icon or logo on top of a
transport, so a new SaaS connector is mostly one entry, and the source-type picker shows a tile per brand.

## Requirements

### Requirement: Declarative brand entries
The backend SHALL hold a static, ordered list of connector brands. Each brand SHALL declare an `id` (unique, stable,
snake_case), a `displayName`, the source `kind` it creates (a kind in `GET /api/connector-types`), that kind's
`transport`, one or more auth types from the auth-type vocabulary, an icon, an optional default base URL, an optional
`oauthProvider` (the token provider an `oauth2` connector of this brand uses), and a logo-usage record. An icon SHALL
be either a generic icon (a plain icon key) or a third-party logo (an asset key). A brand with a third-party logo SHALL
carry a logo-usage record naming the brand's published usage guidelines (URL) and the date they were checked; a brand
with a generic icon SHALL record that no third-party mark is used. The auth-type vocabulary SHALL include
`service_account` (implemented), used only by the `bigquery` and `gcs` brands, `access_key` (implemented), used
only by the `s3` brand, `oauth2_client_credentials` and `oauth2_authorization_code` (implemented), used only by the
`rest_api` brand, and `key_pair` (implemented), used only by the `snowflake` brand. The transport vocabulary SHALL
include `object_storage`, used only by the `gcs` and `s3` brands, and `push`, used only by the `webhook` brand.

#### Scenario: The shipped brands are generic
- **WHEN** the brand list is enumerated
- **THEN** it starts with 8 generic brands, one per pre-existing kind (`rest_api`, `csv`, `dataset`, `sql`, `text`,
  `pdf`, `image`, `bigquery`), in that order, each with a generic icon and a "no third-party mark" logo-usage record;
  auth types are `none`, `bearer`, `api_key`, `oauth2_client_credentials`, `oauth2_authorization_code` for `rest_api`,
  `basic` for `sql`, `service_account` for `bigquery`, and `none` for the other five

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
- **THEN** after the `twitch` brand it holds `snowflake` ("Snowflake", kind `snowflake`, transport `http`, auth types
  `key_pair`, no default base URL), tied to the `snowflakeSource` flag, with a generic icon and a "no third-party mark" record

#### Scenario: The Google Sheets brand
- **WHEN** the brand list is enumerated
- **THEN** after the `snowflake` brand, which follows `twitch` and `webhook`, it holds `google_sheets` ("Google Sheets", kind `rest_api`, transport `http`, auth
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

### Requirement: Accessible brand tiles
Each tile SHALL show the brand's icon and display name. The tiles SHALL form a single-choice group with radio
semantics: the group has an accessible name, exactly one tile is exposed as checked, Tab enters the group at the
checked tile, and arrow keys move and select. The icon SHALL be decorative (the name is the label). Tiles SHALL use
design tokens only, render legibly in the light and dark themes, and wrap to fit a 390px-wide phone screen without
horizontal scroll. An icon key the frontend does not know SHALL render a generic fallback icon, never a broken image.

#### Scenario: Keyboard selection
- **WHEN** focus is on the checked tile and the user presses ArrowRight
- **THEN** the next tile becomes checked and focused, and the modal shows that kind's form

#### Scenario: Phone width
- **WHEN** the Add Source modal is open at 390px wide
- **THEN** every tile is visible by wrapping, and the modal body has no horizontal scroll

#### Scenario: Unknown icon key
- **WHEN** a brand's icon key has no frontend icon
- **THEN** its tile renders the generic fallback icon and its name

### Requirement: Stored connector brand

A connector's stored `config` SHALL carry an optional `brand` (a non-generic brand id). Create SHALL refuse with `400`
a `brand` that is unknown, whose kind differs from the connector's kind, or that declares an `oauthProvider` the
config's `authType`/`oauthProvider` do not match. PATCH SHALL keep the stored `brand` when the request omits it.
`ConnectorAuthShape` SHALL read and write `brand`, so the server's own re-encodes keep it. A row stored before this
field existed SHALL read exactly as before. The connector response SHALL expose `config.brand` when present.

#### Scenario: Old rows still read
- **WHEN** a `connectors.config` value written before this change (no `brand` key) is read and re-encoded
- **THEN** the parsed shape equals the one read before this change, with no brand, and re-encoding adds no `brand` key

#### Scenario: Brand survives an update
- **WHEN** a connector with `config.brand` `google_sheets` is PATCHed without a brand in the request
- **THEN** the stored config still carries `brand` `google_sheets`

#### Scenario: Bad brand on create
- **WHEN** a client creates a connector with `brand` `google_sheets` and `authType` `bearer`, or with an unknown brand
- **THEN** the response is `400` and nothing is stored

### Requirement: Brand-aware create sites

The brand of a connector SHALL be derived by one rule: its stored `brand` if known; else the brand whose
`oauthProvider` equals the connector's `config.oauthProvider`; else the generic brand of its kind. The Add source
modal SHALL pass the selected brand to its form, the connector picker and `CreateConnectorModal`. The picker SHALL list
only connectors whose derived brand is the selected brand. `CreateConnectorModal` and `InlineConnectorSetup` SHALL take
a brand: create a connector of the brand's kind, pre-fill the brand's `defaultBaseUrl` (read-only when the brand
declares an `oauthProvider`), offer only the brand's auth types, and write `config.brand` for a non-generic brand and
`config.oauthProvider` when declared. Callers with no brand (the Connectors page, proposal review) SHALL pass the
generic brand of the kind. The form shown SHALL follow the selected brand, never the first brand found with its kind.

#### Scenario: Form follows the brand, not a look-up by kind
- **WHEN** the brand list has a non-generic brand whose kind is `sql` and the user selects it
- **THEN** that brand's tile is the checked one and the SQL form is shown

#### Scenario: Connector picker filters by derived brand
- **WHEN** the user owns a Sheets connector stored with no `brand` (made before this change), one stored with `brand`
  `google_sheets`, and one plain REST connector
- **THEN** the Google Sheets tile's picker offers the two Sheets connectors and the REST API tile's picker offers only
  the plain one

#### Scenario: Proposal review keeps today's behaviour
- **WHEN** a proposal-review inline connector setup creates a connector
- **THEN** it creates a `rest_api` connector with no `brand`, as before

### Requirement: Connector picker tells a failed list from an empty one

The connector picker shown by every Add source form that offers one (today the REST API and Google Sheets forms)
SHALL, when the user's connector list failed to load, show that the connectors could not be loaded, with a Retry
action, and SHALL NOT say that no connector exists or offer to create one. Retry SHALL request the connector list
again; while that request is in flight Retry SHALL be disabled. If it succeeds the picker SHALL show the loaded list
(or the empty state, if the list is empty); if it fails again the failure and Retry SHALL stay. Retry SHALL NOT clear
or reset any other field of the form. The empty state ("No <brand> Connector yet" with its create offer) SHALL be
shown only when the list loaded and holds no connector of the selected brand. No form SHALL need to opt in to this.

#### Scenario: REST form with a failed connector list
- **WHEN** the user opens the REST API form and the connector list request fails
- **THEN** the picker says the connectors could not be loaded and offers Retry, and there is no "No REST Connector
  yet" text and no "+ Create new Connector" offer

#### Scenario: Retry keeps the form's contents
- **WHEN** the user has typed into the REST API form's fields, the connector list failed to load, and the user
  presses Retry and the list then loads
- **THEN** the list is requested again, the picker shows the user's REST connectors, and every field the user typed
  still holds what was typed

#### Scenario: Retry fails again
- **WHEN** the user presses Retry and the connector list request fails again
- **THEN** the failure and an enabled Retry are shown again, and no empty state appears

#### Scenario: Empty list after a successful load
- **WHEN** the connector list loads and holds no connector of the selected brand
- **THEN** the picker shows "No <brand> Connector yet" with the create offer, and no failure or Retry

#### Scenario: Every picker behaves the same
- **WHEN** the connector list fails to load in the Google Sheets form
- **THEN** it shows the same failure and Retry as the REST API form

### Requirement: The BigQuery brand is behind its flag
The `bigquery` brand SHALL be tied to the `bigquerySource` flag and SHALL keep its place in the brand list. The list the
client shows before the server's list loads, or when that request fails, SHALL hold no brand that a flag can hide, so it
SHALL equal the list the server returns to a caller with every flag off.

#### Scenario: BigQuery hidden while off
- **WHEN** an authenticated client whose tier has `bigquerySource` off sends `GET /api/connector-brands`
- **THEN** the response is `200` and has no element with id `bigquery`

#### Scenario: BigQuery shown while on
- **WHEN** an authenticated client whose tier has `bigquerySource` on sends `GET /api/connector-brands`
- **THEN** the element with id `bigquery` comes directly after `image`

#### Scenario: No flash of the tile
- **WHEN** a user with `bigquerySource` off, or with no answer for it, opens Add source
- **THEN** no BigQuery tile is shown, before or after the brand list loads, even if the received list carries it

### Requirement: The Twitch brand is behind its flag
The brand list SHALL hold `twitch` after the `webhook` brand and directly before `snowflake`, the last brand whose id is its kind: ("Twitch", kind `twitch`, transport `http`, auth types `oauth2`, no default base URL, no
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
