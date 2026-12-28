## ADDED Requirements

### Requirement: A report-only commit skips the code checks
The pre-commit hook SHALL run only its always-run checks when every path that differs between the commit and HEAD is a
report file (a listed document or data extension) under `openspec/changes/`. The always-run checks are the two that read
those files (`check:openspec`, `check:no-credential-leak`) and two cheap checks of the repository and the specs
(`check:repo-integrity`, `check:spec-structure`). In every other case it SHALL run every check: any path outside that
folder, a rename or copy into or out of it, a code file inside it, an empty path list, a merge in progress, or any error
while reading the staged paths. The parity guard SHALL fail when an always-run check does not stand before the skip, and
when the hook holds any line other than `set -e` (required, before the first check), `npm run <name>`, `npm test`,
comments and the one block that the scope script decides.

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
