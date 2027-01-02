## ADDED Requirements

### Requirement: Account deletion covers every table with user data
A test SHALL derive, from the migrated schema, every table that refers to a user directly or through other tables, and SHALL fail with the table's name when a table is neither covered by the account deletion test data nor listed as holding no user data with a reason. `docs/user-reference-inventory.md` SHALL describe what account deletion does with each group of tables.

#### Scenario: A later migration adds a table
- **WHEN** a migration adds a table with a reference to `users` or to a table a user owns, and nothing else is changed
- **THEN** the test fails and names the table
