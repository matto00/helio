# proposal-review-summary Specification

## Purpose
How every proposal review screen (dashboard, pipeline, combined, patch set) presents a proposed change as a readable summary, hides ids, timestamps and inert settings from the default view, and keeps the raw JSON behind a "Show details" toggle.

## Requirements

### Requirement: Proposed changes read as a summary

Every proposal review screen (dashboard, pipeline, combined and patch set) SHALL present each proposed item as a
readable summary: a plain-language kind ("panel", "Output", "data source", "pipeline step", ...), the item's name
when it has one, and the fields that matter, each with a plain label and a short plain value. A value SHALL NOT be
rendered as JSON in the default view. A list of short scalar values SHALL read as those values joined (bounded in
length), not as a count alone.

#### Scenario: A dashboard proposal panel

- **WHEN** a dashboard proposal with an `output` panel bound to an existing Output is reviewed
- **THEN** the panel row shows its title, its panel type, and the bound Output by name
- **AND** the Output's id does not appear in the default view

#### Scenario: A pipeline proposal step

- **WHEN** a pipeline proposal with a step whose config has several settings is reviewed
- **THEN** the step shows its type and one labelled row per meaningful config setting with a plain value
- **AND** no `{` or `"key":` JSON text appears in the default view for that step

#### Scenario: An existing source root

- **WHEN** a pipeline proposal root references an existing data source by id
- **THEN** the root names that source when its name is known, else reads "An existing data source"
- **AND** the source id does not appear in the default view

### Requirement: Patch-set changes show before and after

A patch-set `update` edit SHALL list every changed field with its plain label, its before value and its after value.
When a changed field is a nested object (for example a panel's `config`), the review SHALL list the changed nested
fields (labelled with their path, e.g. "Config › Chart type") rather than an object-to-object line. A `create` edit
SHALL list the new item's meaningful fields; a `delete` edit SHALL name the item being removed. Every edit's header
SHALL name its kind, its operation as a word (Create, Update, Delete) and the item's name when known.

#### Scenario: A nested config change

- **WHEN** a patch set updates a panel's `config.chartType` from `bar` to `line`
- **THEN** the edit shows a row labelled with the config path and "bar" before and "line" after
- **AND** unchanged fields of the panel are not listed

#### Scenario: A stale-target conflict

- **WHEN** applying a patch set is refused because targets changed since the preview
- **THEN** the conflict message names the changed items (by name when known, else by kind) and does not print ids

### Requirement: Noise is hidden from the default view

The default view of every review screen SHALL NOT show ids (an `id` key, any `*Id` key, or a value that looks like an
id), `createdAt`, `updatedAt`, `lastUpdated`, `ownerId` or `meta`, and SHALL NOT show settings that have no effect
when applied. A field that references another object by id (e.g. a bound Output, a source, a pipeline step) is not
noise: it SHALL be shown as that object's name, or its kind when the name is unknown, never as the id. The inert
panel-level fields of a dashboard or combined proposal (`fieldMapping`, `aggregation`, `label`, `unit`, `chartType`,
`xAxisLabel`, `yAxisLabel`, `seriesColors`, `sort`; all ignored by apply) SHALL NOT be shown, and no "Mapping" row
SHALL appear. A review SHALL NOT claim a bound Output is missing before the workspace's Outputs have loaded. The "Includes a custom background" line for a proposal carrying
`appearance` SHALL remain.

#### Scenario: Panel-level field mapping is not shown

- **WHEN** a dashboard or combined proposal panel carries a panel-level `fieldMapping`
- **THEN** no "Mapping" row is shown and the mapping's text does not appear in the default view

#### Scenario: Timestamps and ids are not shown

- **WHEN** a patch-set edit's before and after carry `id`, `createdAt` and `updatedAt` that differ
- **THEN** none of those fields, nor their values, appear in the default view

### Requirement: Raw details stay available

Every review screen SHALL offer the raw proposal (for a patch set: each edit's raw before and after) behind a
"Show details" toggle: a button with `aria-expanded` and `aria-controls`, operable by keyboard, with at least a
44px touch target. While collapsed, the raw content SHALL NOT be in the DOM. When expanded, it SHALL show the
pretty-printed JSON, including ids, with secret values (passwords, tokens, API keys, authorization headers and
the like) replaced by `***`.

#### Scenario: Opening the details

- **WHEN** the person activates "Show details" by keyboard
- **THEN** `aria-expanded` becomes `true` and the raw JSON, including the ids hidden from the summary, is shown

#### Scenario: Secrets stay hidden in the details

- **WHEN** a pipeline proposal's inline SQL root carries a password and the details are open
- **THEN** the password value is not shown and `***` is shown in its place

### Requirement: The details toggle shows a disclosure chevron

The "Show details" toggle SHALL show the same disclosure chevron other disclosures in the app use, pointing to show
its state, hidden from assistive technology.

#### Scenario: The chevron follows the state

- **WHEN** the person opens "Show details"
- **THEN** the chevron turns to its open orientation and `aria-expanded` is `true`

### Requirement: A failed name list says so

When the Outputs list fails to load for a dashboard proposal review (in the conversation card or its full-size
view), the review SHALL show a visible line saying the Outputs could not be loaded, and Apply SHALL stay available.

#### Scenario: The Outputs list fails to load

- **WHEN** a dashboard proposal is reviewed and the Outputs list request fails
- **THEN** the review shows that the Outputs could not be loaded, and Apply is still enabled

### Requirement: Nested settings read as text

A setting whose value is a non-empty object SHALL read as its entries ("Key: value, …"), recursively within the
existing length bound, and never as "an object"; past the bound it SHALL read as a count of settings.

#### Scenario: A patch-set create with a nested config

- **WHEN** a patch-set create edit's `config` holds an object of plain values
- **THEN** the review shows those values as labelled text, not "Config: an object"
