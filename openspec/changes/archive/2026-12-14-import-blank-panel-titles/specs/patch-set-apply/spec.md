## ADDED Requirements

### Requirement: Rollback restores a stored-blank panel title as the default title

A blank title is not restorable under the panel PATCH rule. When a failed apply rolls back an update of a panel whose
captured prior title is empty or whitespace-only, the inverse update SHALL set the title to `"Untitled Panel"` (the
create/import default) and SHALL succeed rather than be refused. Every other captured field is restored exactly.

#### Scenario: Rollback after a later edit fails

- **WHEN** a patch set updates a panel whose stored title is `""`, and a later edit in the same apply fails
- **THEN** the rollback of the panel update succeeds and the panel's title is `"Untitled Panel"`
