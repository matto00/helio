## MODIFIED Requirements

### Requirement: Public dashboard reads may be authorized by a share token

The public dashboard read routes SHALL accept a share token supplied either in the `X-Share-Token` request header
or as the URL query parameter named `token`, and SHALL serve the dashboard's panels and rows when that token is
valid for the dashboard. When both are present, the header SHALL be used and the query parameter ignored; an empty
header SHALL be treated as absent. The query parameter name `token` remains part of the published contract,
because the share URL must itself carry the credential — a link or an embedding frame cannot attach a request
header — and a downstream embed view consumes this exact interface. The web share viewer SHALL read the token from
its page URL and SHALL send it to every public read route in the header, never in the API request's query string.
Serving under a token SHALL return the same representation the public-viewer grant path returns; a token SHALL NOT
widen what is exposed, and the header SHALL NOT be consulted by any route other than these public read routes.

#### Scenario: Panels are readable with a valid token
- **WHEN** an unauthenticated caller requests a dashboard's panels with `?token=<valid token>`
- **THEN** the panels are returned, identically to the public-viewer grant path

#### Scenario: Panels are readable with a valid token in the header
- **WHEN** an unauthenticated caller requests a dashboard's panels with `X-Share-Token: <valid token>` and no query
- **THEN** the panels are returned, identically to the query-token path

#### Scenario: The header wins over the query parameter
- **WHEN** a caller sends `X-Share-Token: <valid token>` and `?token=<invalid token>`
- **THEN** the request is authorized by the header token
- **AND WHEN** a caller sends `X-Share-Token: <invalid token>` and `?token=<valid token>`
- **THEN** the response is the private-resource `404`

#### Scenario: Rows are readable with a valid token
- **WHEN** an unauthenticated caller requests a panel's rows presenting a valid share token for the dashboard
- **THEN** the rows are returned, identically to the public-viewer grant path

#### Scenario: The share viewer never puts the token in an API URL
- **WHEN** the share viewer page is opened at `/dashboards/:id/panels?token=<t>` and loads its panels and data
- **THEN** every API request it makes carries `X-Share-Token: <t>` and no API request URL contains `token=`

#### Scenario: A token does not expose more than a public grant
- **WHEN** a dashboard is read under a valid share token
- **THEN** no field, panel, or row is exposed that the public-viewer grant path would not expose

#### Scenario: Invalid token yields the private-resource response
- **WHEN** an unauthenticated caller requests a dashboard's panels presenting an expired, revoked, or unknown
  token, and no public viewer grant applies
- **THEN** the response is the same `404 Not Found` returned for a private dashboard
