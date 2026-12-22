## ADDED Requirements

### Requirement: The web Add source forms show the creation advisory
When a source is created from the web Add source form for Google Sheets, REST or BigQuery and the create response carries
a `rowCapNotice`, the web UI SHALL show that text verbatim to the creator after the create succeeds. The text SHALL stay
visible until the creator dismisses it, so that closing the Add source modal cannot hide it. The ordinary confirmation
that the source was created SHALL still be shown. When the create response carries no `rowCapNotice`, the form SHALL
show nothing beyond what it shows today. The stored source SHALL NOT carry the advisory.

#### Scenario: REST create over the cap shows the advisory
- **WHEN** a REST source is created from the Add source form and the create response carries a `rowCapNotice`
- **THEN** the creator sees the `rowCapNotice` text verbatim as a warning that stays until dismissed
- **AND** the creator also sees that the source was created

#### Scenario: Google Sheets create over the cap shows the advisory
- **WHEN** a Google Sheets source is created from its Add source form and the create response carries a `rowCapNotice`
- **THEN** the creator sees the `rowCapNotice` text verbatim as a warning that stays until dismissed

#### Scenario: Google Sheets create finishing after the form was left still shows the advisory
- **WHEN** the creator leaves the Google Sheets form while a create is in flight, and the create response carries a
  `rowCapNotice`
- **THEN** the creator still sees the `rowCapNotice` text verbatim as a warning that stays until dismissed

#### Scenario: BigQuery create over the cap shows the advisory
- **WHEN** a BigQuery source is created from its Add source form and the create response carries a `rowCapNotice`
- **THEN** the creator sees the `rowCapNotice` text verbatim as a warning that stays until dismissed

#### Scenario: A create under the cap shows no advisory
- **WHEN** a Google Sheets, REST or BigQuery source is created and the create response carries no `rowCapNotice`
- **THEN** no advisory is shown, and only the existing created confirmation appears
