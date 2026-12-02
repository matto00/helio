## ADDED Requirements

### Requirement: The filter step's supported operators are owned by the engine

The set of operators a `filter` condition may use SHALL be the set the filter engine evaluates. Write-time
validation, analyze warnings, and agent-facing documentation SHALL derive the set from that one source, so a
documented or accepted operator can never be one the engine evaluates as "no match". No alias (such as `neq`) SHALL be
added.

#### Scenario: Every supported operator is evaluated by the engine
- **WHEN** each supported operator is evaluated against a row that satisfies it
- **THEN** the row is kept

#### Scenario: An unsupported operator is not documented
- **WHEN** an agent reads the filter config contract
- **THEN** it lists exactly the supported operators

### Requirement: Analyze warns about a stored invalid filter configuration without changing runs

When an analyzed pipeline (stored or proposed) contains a `filter` step whose configuration, as analyze reads it, the
write surfaces would reject, analyze SHALL report a non-blocking warning for that step naming the field path. The warning SHALL NOT change
the analyze validity verdict, the run gate, scheduled runs, auto-runs or manual runs: a stored invalid filter keeps
loading and evaluating exactly as before.

#### Scenario: Stored unknown operator reported by analyze
- **GIVEN** a stored `filter` step with operator `neq`
- **WHEN** the pipeline is analyzed
- **THEN** analyze returns a warning for that step naming `conditions[0].operator`
- **AND** the step's validation status and the pipeline's run eligibility are unchanged

#### Scenario: Proposed flat filter reported by proposal analyze
- **WHEN** a pipeline proposal containing a `filter` step whose config is the flat `{field, operator, value}` shape is
  analyzed
- **THEN** analyze returns a warning for that step stating the config is not `{combinator, conditions}`

#### Scenario: An empty filter is not warned about
- **GIVEN** a stored `filter` step whose config is `{"combinator":"AND","conditions":[]}` (the editor's default draft,
  and also how an earlier flat-shape write was stored)
- **WHEN** the pipeline is analyzed
- **THEN** analyze returns no `filter` configuration warning for that step
