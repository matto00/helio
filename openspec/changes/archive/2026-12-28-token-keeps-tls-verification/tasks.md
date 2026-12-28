## Standing Constraints

- [C1] No secrets file is read, searched, copied or printed, and no environment is dumped.
- [C2] Red first: the wire test runs red against today's code and its verbatim output is committed before any implementation code.
- [C3] The rule has one copy (D2). Do not add a second early check that can hide a break in it.
- [C4] Local only: no push, no PR, until the driver gives the slot.

## 1. Red

- [x] 1.1 Route spec through the full `ApiRoutes` with a REAL personal access token and a real session: a token's `PATCH {config:{tlsMode:"insecure"}}` on a `verify` SQL source is `403` with the D4 sentence, and the whole stored row is unchanged
- [x] 1.2 Race specs: another transaction holds the row with `verify` written, not yet committed. A token's rename, and a token's `{rowCap}` edit that read the old row, must both leave `verify` in place
- [x] 1.3 Save the verbatim red output as `red-run/*.txt` and commit it with the specs

## 2. Backend

- [x] 2.1 D1: protection order and `weakens` on `SqlTlsMode`, with a spec over every pair of modes
- [x] 2.2 D2: `DataSourceRepository.update` decides on the locked row and answers the typed refusal; adapt its callers
- [x] 2.3 D3: `DataSourceRepository.rename`; `DataSourceService.update` uses it
- [x] 2.4 D4: `403` and `409` in `SourceConfigEditService`, a small change

## 3. Tests

- [x] 3.1 With a token: `insecure` to `verify`, `null`, an unchanged value (both modes), `rowCap`, `query` and a rename still work
- [x] 3.2 With a token on `verify`: `insecure` alone, with `name`, with `rowCap` and with `query` is `403`; no name, config, `updated_at` or audit row is written, and the source is not contacted
- [x] 3.3 With a session the same edit is `200`
- [x] 3.4 V155: a row stored `insecure` as the migration wrote it, and a row with no `tlsMode` key, inserted as raw SQL; a token's edits on each
- [x] 3.5 D5 and D7: a password in the patch is `400`, a bad `rowCap` is `400`, a stranger is `404`, an empty stored password lets a token through
- [x] 3.6 A patch-set rename, its rollback and its undo leave the stored config byte for byte
- [x] 3.7 A refusal's body and log carry no password
- [x] 3.8 Mutations, each shown red then reverted: drop the token check; drop the lock; swap the order; drop the password check; rename writes the config again; `403` in place of `409`

## 4. Docs and contracts

- [x] 4.1 helio-mcp `UPDATE_DATA_SOURCE_DESCRIPTION` and its tests
- [x] 4.2 The `tlsMode` description in `schemas/sources/patch-data-source-request.schema.json`
- [x] 4.3 `.claude/skills/helio-api-contract/SKILL.md`: the `PATCH` and `tlsMode` entries

## 5. Gates

- [x] 5.1 The affected backend suites, the helio-mcp suite, lint, typecheck, format, schema and OpenSpec checks
