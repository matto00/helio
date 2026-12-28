## ADDED Requirements

### Requirement: A report-only commit skips the code checks
The pre-commit hook SHALL run only the checks that read `openspec/changes/` when every path that differs between the commit and HEAD is a report file
(a listed document or data extension) under `openspec/changes/`. In every other case it SHALL run every check: any path
outside that folder, a rename or copy into or out of it, a code file inside it, an empty path list, a merge in progress,
or any error while reading the staged paths. The parity guard SHALL fail when a check that reads `openspec/changes/` is
not on the always-run part, or when the skip is not decided by the scope script alone.

#### Scenario: Only reports
- **WHEN** a commit adds, changes or deletes only report files under `openspec/changes/`
- **THEN** the hook runs the checks that read those files, says that it skipped the code checks, and does not run jest

#### Scenario: Mixed commit
- **WHEN** a commit holds report files and one file outside `openspec/changes/`
- **THEN** the hook runs every check

#### Scenario: Rename out of the folder
- **WHEN** a file is renamed from `openspec/changes/` to another folder, or the other way
- **THEN** the hook runs every check

#### Scenario: Code inside the folder
- **WHEN** a commit adds a `.mjs`, `.ts` or `.scala` file under `openspec/changes/`
- **THEN** the hook runs every check

#### Scenario: Amend with a report
- **WHEN** a commit is amended and the staged change compared with HEAD holds only report files
- **THEN** the hook skips the code checks, because HEAD's code passed the hook when it was committed

#### Scenario: The staged paths can't be read
- **WHEN** git fails or lists no path
- **THEN** the hook runs every check
