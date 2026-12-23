# same-hash-wide-rows Specification

## Purpose
Code that runs on a pipeline row after a step (writes, size measures, read-time ordering, summaries) stays linear when the
row's column names share one String hash code, and gives byte-identical output on ordinary data.

## Requirements

### Requirement: Wide-row consumers stay linear for same-hash column names

The pivot row build, the engine row-size measure, every engine-row-to-JSON write conversion, the read-time row ordering
and the Output summary grouping SHALL each cost time linear (up to a logarithm) in the number of column names or cell
texts, including when 16,000 of them share one String hash code. No refusal or limit SHALL be added for such names.

#### Scenario: A pivot over 16,000 same-hash values

- **WHEN** a pivot produces a row with 16,000 generated column names that share one hash code
- **THEN** building, measuring, converting and ordering that row each costs less process CPU than building one
  immutable `HashMap` of the same names, measured in the same test run

#### Scenario: Summary grouping over same-hash cell texts

- **WHEN** an Output summary groups 16,000 rows whose group-by cell texts share one hash code
- **THEN** the grouping costs less process CPU than one immutable `HashMap` of those texts, measured in the same run

#### Scenario: No refusal

- **WHEN** a pivot generates more than 8 column names with one hash code
- **THEN** the step and every consumer succeed with the same values as for ordinary names

### Requirement: Ordinary data gives byte-identical output

For rows whose column names do not crowd one hash code, every changed path SHALL produce the same JSON text as before
the change, with the same field order within a row and the same row order.

#### Scenario: Ordinary wide rows

- **WHEN** an ordinary pivot output, write conversion, ordered read or summary is produced
- **THEN** its `compactPrint` text and row order equal those of the previous implementation
