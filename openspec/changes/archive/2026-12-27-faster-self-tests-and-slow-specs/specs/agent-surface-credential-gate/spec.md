## ADDED Requirements

### Requirement: The self-test proves its skip handling without repeating its cases
The self-test SHALL run each of its cases once per invocation. The probe that proves how a skipped case is reported SHALL
start the shipped self-test entry with a forced skip, run no other case in it, and go through the same final summary as a
full run. A forced-skip run SHALL name that no case ran, and SHALL exit non-zero in continuous integration.

#### Scenario: A forced skip in continuous integration
- **WHEN** the entry runs with a forced skip and `CI` set
- **THEN** it exits non-zero, names the skipped case and prints the fatal-skip token

#### Scenario: A forced skip outside continuous integration
- **WHEN** the entry runs with a forced skip and `CI` not set
- **THEN** it exits zero, and its output says that no case ran
