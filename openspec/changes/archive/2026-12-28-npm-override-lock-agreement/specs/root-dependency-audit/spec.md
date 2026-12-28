## ADDED Requirements

### Requirement: a lock file that does not follow package.json fails CI

CI SHALL fail when the lock file of the repository root, `frontend/` or `helio-mcp/` does not satisfy its `package.json`, `overrides` included, even when `npm ci` accepts it. The check SHALL use no network and SHALL fail when it cannot read a tree.

#### Scenario: an override the lock file ignores

- **WHEN** an `overrides` entry demands a version range and the lock file holds a version outside it
- **THEN** the check fails and names the package, its locked version and the directory

#### Scenario: the three trees agree

- **WHEN** every locked version satisfies `package.json` and its overrides
- **THEN** the check passes

#### Scenario: the check cannot read a tree

- **WHEN** npm is missing, or a lock file cannot be parsed
- **THEN** the check fails
