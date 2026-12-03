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
`dist/`; it SHALL NOT contain `src/`, tests, `scripts/`, `e2e/`, fixtures or any `.env*` file. The contents check
SHALL judge a build made from an empty `dist/`, so a compiled file left over from an earlier build can never pass it,
and SHALL fail when a packed `dist/` file has no corresponding source file under `helio-mcp/src/`.

#### Scenario: Contents check

- **WHEN** the contents check runs `npm pack --dry-run --json` in `helio-mcp/`
- **THEN** it passes only if every listed path is on the allow-list, and fails naming any other path

#### Scenario: Stale dist from an earlier build

- **WHEN** `helio-mcp/dist/` holds a `.js` file whose source no longer exists (or is excluded from the build) and the
  contents check runs
- **THEN** that file is not in the judged tarball listing, and the check's verdict is the same as on a fresh clone

#### Scenario: Packed file with no source

- **WHEN** a packed path `dist/<p>.js` has no `src/<p>.ts` file in the package source tree
- **THEN** the check fails naming that path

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

### Requirement: Package metadata

`helio-mcp/package.json` and the repository root `package.json` SHALL both declare `"license": "GPL-3.0-only"`, and
`helio-mcp/LICENSE` SHALL stay byte-identical to the root `LICENSE`. The helio-mcp `description` SHALL describe the
server as able to build and edit Helio workspaces (not read-only) and SHALL name how to run it (`npx -y helio-mcp`).

#### Scenario: Licence fields

- **WHEN** the test suite reads both `package.json` files
- **THEN** each `license` is exactly `GPL-3.0-only`

#### Scenario: Description

- **WHEN** the test suite reads `helio-mcp/package.json`
- **THEN** the description names `npx -y helio-mcp` and does not describe the server as read-only

### Requirement: Package page links

Every link in `helio-mcp/README.md` that points outside `helio-mcp/` SHALL be an absolute
`https://github.com/matto00/helio/blob/main/<path>` (or `/tree/main/<path>`) URL whose `<path>` exists in the
repository; the README SHALL contain no relative link that leaves the package.

#### Scenario: Relative link outside the package

- **WHEN** the README contains a link such as `../docs/helio-mcp-npm.md`
- **THEN** the README test fails naming the link

#### Scenario: Absolute link to a missing file

- **WHEN** the README links `https://github.com/matto00/helio/blob/main/docs/does-not-exist.md`
- **THEN** the README test fails naming the link

### Requirement: Creating a PAT on the package page

The README SHALL first tell a production user to create a token in the Helio web app's Settings page,
"Personal access tokens" section, and SHALL keep the API commands for a local development backend, labelled as such.

#### Scenario: Production reader

- **WHEN** a user reads the README's PAT section on npmjs.com
- **THEN** the first instruction names the web app's Settings page and its "Personal access tokens" section

### Requirement: Connection failure message

When a request to the Helio API fails before any HTTP response (DNS, refused connection, network), the tool error
SHALL name the configured base URL (masked as today), SHALL tell the user to check `HELIO_API_BASE_URL` and their
network connection, and SHALL mention checking that the backend is running only as the local-backend case. It SHALL
NOT suggest the PAT, since a reachable server answers a bad PAT with a 401.

#### Scenario: Production user offline

- **WHEN** the server targets `https://api.helioapp.dev` and the fetch rejects with a network error
- **THEN** the error text names the URL, `HELIO_API_BASE_URL` and the network, and does not end at "Is it running?"

### Requirement: Tag filter check fails closed on undefined bracket syntax

The workflow tag-namespace check SHALL reject (fail with an error naming the pattern) a tag filter pattern containing
a bracket expression whose first character is `^` or `!`, because GitHub's filter syntax does not define bracket
negation; it SHALL NOT interpret such a pattern as a negated class.

#### Scenario: Caret bracket

- **WHEN** a workflow's `tags` filter contains `v[^0]*`
- **THEN** the check fails naming that pattern
