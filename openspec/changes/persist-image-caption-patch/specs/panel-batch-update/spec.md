## MODIFIED Requirements

### Requirement: Config-patch batch updates persist every typed-config column
When `POST /api/panels/updateBatch` is called with `fields: ["config"]`, the backend MUST persist
every typed-config column produced for the patched panel — placement fields (`outputId`, `title`,
`appearance`) for an output panel, or the relevant content columns for a content panel (including an
image panel's `caption`) — not a fixed subset. The set of columns written by the batch config-patch
path MUST be the same set written by the single-panel `PATCH /api/panels/:id` path, sourced from one
shared definition, so the two paths cannot silently diverge as new config columns are added. Every
nullable typed-config column of the panels table MUST be in that shared set, and a test MUST fail when
one is not. An image panel's `caption` MUST follow the same absent / null-or-blank / value semantics as
`PATCH /api/panels/:id`. Aggregation is no longer a panel-level concept (HEL-292 is retired; see
`panel-viz-aggregation`'s removal) — the output-panel scenarios are retargeted to the surviving
output-placement fields.

#### Scenario: Batch config patch persists a metric panel's aggregation spec
- **GIVEN** an output panel with no title override set
- **WHEN** a client sends `POST /api/panels/updateBatch` with
  `fields: ["config"], panels: [{ id: "p1", config: { title: "Q3 Revenue" } }]`
- **THEN** the panel's `title` column is persisted and a subsequent read of the panel reflects
  `"Q3 Revenue"`

#### Scenario: Batch config patch persists a chart panel's aggregation spec
- **GIVEN** an output panel with no appearance override set
- **WHEN** a client sends `POST /api/panels/updateBatch` with
  `fields: ["config"], panels: [{ id: "p1", config: { appearance: { accentColor: "#3366ff" } } }]`
- **THEN** the panel's `appearance` column is persisted and a subsequent read of the panel reflects
  `{ accentColor: "#3366ff" }`

#### Scenario: Batch config patch stores a new image caption
- **GIVEN** an image panel with `caption: "Old caption"`
- **WHEN** a client sends `POST /api/panels/updateBatch` with
  `fields: ["config"], panels: [{ id: "p1", config: { caption: "New caption" } }]`
- **THEN** a subsequent read of the panel returns `caption: "New caption"`

#### Scenario: Batch config patch clears an image caption with null
- **GIVEN** an image panel with `caption: "Old caption"`
- **WHEN** a client sends `POST /api/panels/updateBatch` with
  `fields: ["config"], panels: [{ id: "p1", config: { caption: null } }]`
- **THEN** a subsequent read of the panel omits `caption`

#### Scenario: Batch config-patch column set stays in parity with the single-panel replace path
- **WHEN** a new typed-config column is added to the panels table
- **THEN** the batch config-patch path and the single-panel PATCH path, sourced from the same shared
  column-list definition, both write it, and a test fails if the shared set omits it
