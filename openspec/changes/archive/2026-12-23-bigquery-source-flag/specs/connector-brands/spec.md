## ADDED Requirements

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
