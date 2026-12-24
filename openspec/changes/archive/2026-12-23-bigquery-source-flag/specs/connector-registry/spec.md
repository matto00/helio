## MODIFIED Requirements

### Requirement: SourceTypeToggle renders from the registry
The Add Source modal's source-type picker SHALL render one tile per connector brand from a
`GET /api/connector-brands`-backed list rather than a hardcoded set, and SHALL NOT request `GET /api/connector-types`.
For the kinds no feature flag can hide it SHALL render 7 tiles: the 7 pre-change tiles in the same order, with the same
labels, as the pre-change button row. For a user the `bigquerySource` flag is on for, "Google BigQuery" SHALL follow
them. Any other flagged brand's tile SHALL come after those, in brand-list order, only while its flag is on for the user.
The selection SHALL be a brand id; the source kind (and so the form shown) SHALL be the selected brand's kind, so
choosing a tile shows the same form the matching button showed. The picker SHALL be mounted once for the configure
step, above the name field and the kind-specific form, so changing the selection never remounts it or loses focus.
Until the list loads, or if the fetch fails, the picker SHALL render a fallback list identical to the brand registry's
entries that no feature flag can hide, so it never renders empty and never shows a tile the user's flags would remove.

#### Scenario: Toggle renders the same options as before for existing kinds
- **WHEN** `AddSourceModal` opens, the brand list has loaded and every flag is off for the user
- **THEN** the picker renders exactly 7 tiles, in the order REST API, CSV File, Manual, SQL Database, Text/Markdown,
  PDF, Image, with those labels

#### Scenario: BigQuery follows them while its flag is on
- **WHEN** `AddSourceModal` opens, the brand list has loaded and only `bigquerySource` is on for the user
- **THEN** the picker renders exactly 8 tiles: those 7, then "Google BigQuery"

#### Scenario: Choosing a tile selects the same source kind as before
- **WHEN** the user chooses the "SQL Database" tile
- **THEN** the modal shows the SQL source form, exactly as choosing the "SQL Database" button did before this change

#### Scenario: Choosing the BigQuery tile shows the BigQuery form
- **WHEN** a user the `bigquerySource` flag is on for chooses the "Google BigQuery" tile
- **THEN** the modal shows the BigQuery source form, not the CSV or SQL form

#### Scenario: Arrowing across form layouts keeps focus
- **WHEN** focus is on the checked "CSV File" tile and the user presses ArrowRight, then ArrowRight again
- **THEN** "Manual" and then "SQL Database" become checked in turn, the matching form shows each time, and focus stays
  on the newly checked tile

#### Scenario: Fetch failure keeps the fallback tiles
- **WHEN** `GET /api/connector-brands` fails
- **THEN** the picker still renders the 7 fallback tiles and stays usable
