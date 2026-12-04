## MODIFIED Requirements

### Requirement: Harness payloads match the current tool input schemas

Every write-tool call the harness makes SHALL use a payload accepted by that tool's current input schema, and a
mechanical check SHALL fail when any such payload is rejected by the registered tool's input schema.

#### Scenario: Current-shape run passes

- **WHEN** the harness runs against a healthy backend with a valid bootstrap credential
- **THEN** every step, including pipeline creation with a `roots` array, succeeds and the run exits zero

#### Scenario: A drifted payload is caught without a backend

- **WHEN** a harness payload no longer satisfies its tool's input schema (e.g. `create_pipeline` sent `source`
  instead of `roots`)
- **THEN** the automated drift check fails and names the schema violation

#### Scenario: A new write call without a checked payload is caught

- **WHEN** the harness calls a write tool whose payload is not covered by the drift check
- **THEN** the drift check fails

#### Scenario: A write call in a module the harness imports is caught

- **WHEN** a module the harness entry script reaches through its relative imports under the harness scripts
  directory, directly or transitively, calls a write tool outside the checked payload builders
- **THEN** the drift check fails and names the module and the tool

#### Scenario: A newly split-out harness module is covered without editing the check

- **WHEN** a new module is added under the harness scripts directory and imported by the harness, and it calls a write
  tool outside the checked payload builders
- **THEN** the drift check fails with no change to the list of scanned files

#### Scenario: A broken import walk cannot pass vacuously

- **WHEN** the set of harness modules the check derives is empty or does not include the harness entry script
- **THEN** the drift check fails
