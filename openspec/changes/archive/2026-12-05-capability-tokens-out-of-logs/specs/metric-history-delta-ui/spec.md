## MODIFIED Requirements

### Requirement: Public dashboards use the public history route
On a public dashboard the metric panel SHALL read history only from the token-authorized public history route and
SHALL render the headline, delta, note, sparkline and provenance row by the same rules. The share token SHALL be
sent in the `X-Share-Token` request header, never in the request URL.

#### Scenario: Public delta
- **WHEN** a public viewer opens a shared dashboard whose metric Output has a 7d baseline
- **THEN** the panel shows the delta, fetched from `/api/dashboards/:dashboardId/panels/:panelId/history` with the
  share token in the `X-Share-Token` header and no `token` query parameter
