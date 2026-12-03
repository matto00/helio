# helio-mcp-npm-distribution Specification

## Purpose
Defines how helio-mcp is distributed on npm: what the published tarball contains, which backend a bare `npx -y
helio-mcp` targets, and how a release is published from a tag.

## Requirements

### Requirement: Production default base URL

The stdio server SHALL target `https://api.helioapp.dev` when `HELIO_API_BASE_URL` is unset or blank, and SHALL
target the value of `HELIO_API_BASE_URL` (validated as today) when it is set.

#### Scenario: Only HELIO_PAT set

- **WHEN** the server starts with `HELIO_PAT` set and `HELIO_API_BASE_URL` unset
- **THEN** its startup line reports `targeting https://api.helioapp.dev` and every API request goes to that origin

#### Scenario: Local override

- **WHEN** the server starts with `HELIO_API_BASE_URL=http://localhost:8080`
- **THEN** every API request goes to `http://localhost:8080`

### Requirement: Launch through the package bin

The server SHALL start when launched through the npm `bin` symlink (`node_modules/.bin/helio-mcp`), as `npx` does,
and SHALL NOT start when its module is merely imported.

#### Scenario: npx-style symlink launch

- **WHEN** the built entry is executed through a symlink to `dist/index.js`
- **THEN** it prints its targeting line and answers `initialize` and `tools/list` over stdio

### Requirement: Tests never reach production

helio-mcp's test suite, verify scripts and e2e scripts SHALL never send a request to the production API host; a
helio-mcp test that attempts one SHALL fail.

#### Scenario: A test relies on the default

- **WHEN** a helio-mcp test triggers a fetch to `api.helioapp.dev`
- **THEN** the test fails with a message naming the production host, and no network request is made

### Requirement: Tarball contents

The packed npm tarball SHALL contain only `package.json`, `README.md`, `LICENSE` and compiled runtime files under
`dist/`; it SHALL NOT contain `src/`, tests, `scripts/`, `e2e/`, fixtures or any `.env*` file.

#### Scenario: Contents check

- **WHEN** the contents check runs `npm pack --dry-run --json` in `helio-mcp/`
- **THEN** it passes only if every listed path is on the allow-list, and fails naming any other path

### Requirement: Tag-driven publish

A workflow SHALL publish helio-mcp to npm only on a pushed tag matching `helio-mcp-v*` whose version equals
`helio-mcp/package.json`'s `version`, after build, typecheck, tests and the contents check pass, with npm provenance.
No other workflow SHALL trigger on `helio-mcp-v*` tags (an unfiltered `push` trigger counts as triggering), and the publish workflow SHALL NOT trigger on `v*` tags.

#### Scenario: App release tag

- **WHEN** a `v0.10.3` tag is pushed
- **THEN** the publish workflow does not run

#### Scenario: Unmerged commit

- **WHEN** `helio-mcp-v0.1.0` is pushed on a commit not reachable from `main`
- **THEN** the publish workflow fails before publishing

#### Scenario: Version mismatch

- **WHEN** `helio-mcp-v0.2.0` is pushed while `package.json` says `0.1.0`
- **THEN** the publish workflow fails before publishing
