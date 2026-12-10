## ADDED Requirements

### Requirement: The group kind is covered by the schema drift guard

`npm run check:schemas` SHALL treat `group` as a canonical panel kind, so every parity-checked panel-kind enum and
const group under `schemas/` carries it. Agent-facing proposal surfaces SHALL exclude `group` with a recorded reason
until proposal support ships, and the guard SHALL keep failing if `group` is dropped from a checked surface.

#### Scenario: group dropped from the panel schema
- **WHEN** the `group` branch is removed from `schemas/panels/panel.schema.json` and the check runs
- **THEN** it exits non-zero naming that schema and `missing: group`
