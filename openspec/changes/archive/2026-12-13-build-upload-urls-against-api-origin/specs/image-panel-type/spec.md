## MODIFIED Requirements

### Requirement: Image panel renders a stored URL with configurable fit
When a panel has `type: "image"`, the panel body SHALL render an `<img>` element sourced from the
panel's `imageUrl`. The CSS `object-fit` property SHALL be set to the panel's `imageFit` value
(`contain`, `cover`, or `fill`). When `imageFit` is absent the default SHALL be `contain`.
No DataType binding is required for image panels. `imageUrl` MAY be an absolute `http://` or
`https://` URL, a root-relative internal upload path (`/api/uploads/image/<id>`), or an upload ref
(`helio://uploads/image/<id>`, `<id>` a single safe path segment); all SHALL render identically. An
internal upload path or upload ref SHALL be requested from the API origin the client uses
for every other API call (the configured API base URL), never from the page's own origin, so it
loads when the frontend and the API are served from different origins; when no API base URL is
configured (same-origin development) the path is requested root-relative. Any other value
(unparseable, non-http(s) absolute scheme) SHALL be treated as no image (placeholder rendering).

#### Scenario: Image panel with URL renders the image
- **WHEN** a panel with `type: "image"` has a non-null absolute `imageUrl` and is displayed in the grid
- **THEN** the panel body shows an `<img>` element with `src` set to `imageUrl`
- **AND** the image fills the panel body using the configured `imageFit` value

#### Scenario: Image panel without URL renders a placeholder
- **WHEN** a panel with `type: "image"` has a null `imageUrl`
- **THEN** the panel body shows a grey placeholder with an image icon

#### Scenario: Image panel defaults to contain fit
- **WHEN** a panel with `type: "image"` has a non-null `imageUrl` and `imageFit` is null
- **THEN** the panel body renders the image with `object-fit: contain`

#### Scenario: Image panel with cover fit
- **WHEN** a panel with `type: "image"` has `imageFit: "cover"`
- **THEN** the panel body renders the image with `object-fit: cover`

#### Scenario: Image panel with fill fit
- **WHEN** a panel with `type: "image"` has `imageFit: "fill"`
- **THEN** the panel body renders the image with `object-fit: fill`

#### Scenario: Image panel with an internal upload URL renders the image
- **WHEN** the API base URL is `https://api.example.test` and a panel with `type: "image"` has
  `imageUrl: "/api/uploads/image/<id>"`
- **THEN** the panel body shows an `<img>` element with `src` set to
  `https://api.example.test/api/uploads/image/<id>`, never the root-relative path

#### Scenario: Image panel with a helio upload ref renders the image
- **WHEN** the API base URL is `https://api.example.test` and a panel with `type: "image"` has
  `imageUrl: "helio://uploads/image/<id>"`
- **THEN** the `<img>` `src` is `https://api.example.test/api/uploads/image/<id>`, not the placeholder

#### Scenario: Internal upload URL on the public share viewer
- **WHEN** a public (shared) dashboard with an image panel whose `imageUrl` is
  `/api/uploads/image/<id>` is viewed and the API base URL is `https://api.example.test`
- **THEN** the `<img>` `src` is `https://api.example.test/api/uploads/image/<id>`

#### Scenario: Same-origin development keeps the root-relative path
- **WHEN** no API base URL is configured and an image panel has `imageUrl: "/api/uploads/image/<id>"`
- **THEN** the `<img>` `src` is `/api/uploads/image/<id>`
