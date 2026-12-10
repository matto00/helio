## MODIFIED Requirements

### Requirement: A collection Output renders one metric item per loaded row
An `output` panel bound to a collection-kind Output SHALL render one item per loaded row of the Output's rows, each item
produced by applying the Output's `fieldMapping` (`value`, `label`, `unit` slots) to that row. Each item SHALL reuse the
Metric renderer (large value, its unit on its own line beneath the value, label) and apply the Output's `format` and `conditionalFormats`
to its own raw value.

#### Scenario: Multi-row Output expands to N items
- **WHEN** a collection Output with `value` and `label` mapped has 5 loaded rows
- **THEN** the panel body renders exactly 5 metric items, each showing that row's mapped value and label

#### Scenario: Item slots resolve per row
- **WHEN** two rows carry different values in the column mapped to `value`
- **THEN** the two rendered items show their own row's value, not a shared one

#### Scenario: Format applies to every item
- **WHEN** the collection Output's `config.format` is `"percent"`
- **THEN** every rendered item shows its value in the percent display style
