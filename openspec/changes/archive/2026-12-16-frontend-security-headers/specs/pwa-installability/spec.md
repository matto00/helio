## ADDED Requirements

### Requirement: The service worker leaves token pages to the network
`navigateFallbackDenylist` SHALL exclude every page in the token page list, with or without a query or a trailing slash, so their navigations are answered by the host with `Referrer-Policy: no-referrer`. Other app routes SHALL still be answered by the precached shell.

#### Scenario: Share page with a controlling worker
- **WHEN** a browser with an active service worker opens `/dashboards/<id>/panels?token=<t>`
- **THEN** the document comes from the network with `Referrer-Policy: no-referrer`

#### Scenario: Ordinary dashboard route
- **WHEN** the same browser opens `/dashboards/<id>`
- **THEN** the service worker answers with the app shell
