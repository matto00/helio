## MODIFIED Requirements

### Requirement: Not-previewed nodes show saved data labelled stale
An Output whose node is not previewed (an AI step or downstream of one), whose node has no draft rows to show, or whose pipeline has no usable sample (sample error, an image source, no sample for this viewer, a billed source whose sample is not loaded, or a joined source larger than its sample, see `billed-source-reads`) SHALL render its saved rows from one `GET /api/outputs/:id/rows` per page load, labelled stale while a draft exists. An Output bound to a pipeline root SHALL render the root's sample frame and SHALL NOT show the "live" marker. Live columns and saved panel columns, including a saved table panel with no column order configured, SHALL both be ordered by the Output's declared schema, then any column the schema does not name in ascending code-point order, so an order-dependent render (a table with no column config, a chart with no x-axis mapping) is the same in the live view and on a saved panel, including for column names that are integer-like. A saved panel whose rows carry no column list (an old cached window) SHALL keep its previous ordering.

#### Scenario: Output below an AI step
- **WHEN** a draft exists and the displayed Output's node is downstream of an AI step
- **THEN** the view renders the Output's saved rows and labels them stale

#### Scenario: No usable sample
- **WHEN** the root source's sample failed to load
- **THEN** the view renders the Output's saved rows instead of a never-ending loading state

#### Scenario: Same column order live and saved
- **WHEN** an Output with schema columns `zeta, 10, alpha` and no column config is rendered as a table live and on a saved table panel
- **THEN** both show the columns in the order `zeta, 10, alpha`

