## ADDED Requirements

### Requirement: A rows read names the saved table it read
`GET /api/outputs/:id/rows` and `GET /api/dashboards/:dashboardId/panels/:panelId/rows` SHALL answer with `version`, an
opaque string that is the same for two reads of the same saved rows and different once a write has changed them. A read
that a write overtook SHALL get a value no other read has. A read of a table without a version row (never written, or not
since versions began) SHALL carry no `version`. The price and limits of the joint read do not change.

#### Scenario: Two pages of one table
- **WHEN** two pages of an Output are read with no write between them
- **THEN** both carry the same `version`
