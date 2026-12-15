## ADDED Requirements

### Requirement: Undo restores a stored-blank panel title as the default title

A blank title is not restorable under the panel PATCH rule. When undo restores a panel whose captured pre-apply title
is empty or whitespace-only, it SHALL set the title to `"Untitled Panel"` (the create/import default) and the restore
SHALL succeed rather than be refused. This is the one exception to restoring the exact pre-apply title.

#### Scenario: Undo of a patch set that renamed a stored-blank panel

- **WHEN** a patch set renames a panel whose stored title is `""` to `"Revenue"`, and that patch set is undone
- **THEN** the undo succeeds and the panel's title is `"Untitled Panel"`
