# connector-brands Specification

## Purpose
Declarative connector brands: a thin, config-only layer that puts a name, auth types and an icon or logo on top of a
transport, so a new SaaS connector is mostly one entry, and the source-type picker shows a tile per brand.

## Requirements

### Requirement: Declarative brand entries
The backend SHALL hold a static, ordered list of connector brands. Each brand SHALL declare an `id` (unique, stable,
snake_case), a `displayName`, the source `kind` it creates (a kind in `GET /api/connector-types`), that kind's
`transport`, one or more auth types from the auth-type vocabulary, an icon, an optional default base URL, and a
logo-usage record. An icon SHALL be either a generic icon (a plain icon key) or a third-party logo (an asset key). A
brand with a third-party logo SHALL carry a logo-usage record naming the brand's published usage guidelines (URL) and
the date they were checked; a brand with a generic icon SHALL record that no third-party mark is used. The auth-type
vocabulary SHALL include `service_account` (implemented), used only by the `bigquery` brand.

#### Scenario: The shipped brands are generic
- **WHEN** the brand list is enumerated
- **THEN** it holds exactly 8 brands, one per current kind (`rest_api`, `csv`, `dataset`, `sql`, `text`, `pdf`,
  `image`, `bigquery`), in that order, each with a generic icon and a "no third-party mark" logo-usage record; auth
  types are `none`, `bearer`, `api_key` for `rest_api`, `basic` for `sql`, `service_account` for `bigquery`, and
  `none` for the other five

#### Scenario: A logo without a usage check is rejected
- **WHEN** a brand declares a third-party logo with no checked usage record
- **THEN** the registry invariant test fails

#### Scenario: Every brand names a real kind with the matching transport
- **WHEN** each brand's `kind` is looked up in the connector-types registry
- **THEN** the kind exists and the brand's `transport` equals that kind's `transport`

### Requirement: GET /api/connector-brands returns the brands
The backend SHALL expose `GET /api/connector-brands` in the authenticated route tree, returning a JSON array, one
element per brand in list order, each `{id, displayName, kind, transport, authTypes, icon: {type, key},
defaultBaseUrl?}` where `icon.type` is `generic` or `logo`. The logo-usage record SHALL NOT be on the wire. An
unauthenticated request SHALL get `401`.

#### Scenario: Authenticated client fetches the brands
- **WHEN** an authenticated client sends `GET /api/connector-brands`
- **THEN** the response is `200` with the 8 brands, byte-equal to the shared fixture the frontend tests read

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
