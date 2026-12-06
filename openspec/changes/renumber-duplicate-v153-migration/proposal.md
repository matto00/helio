## Why

HEL-1857 and HEL-1858 each merged a Flyway migration numbered V153. Flyway refuses to start with
`Found more than one migration with version 153`, so every backend and e2e CI job on main (run 47652641873) and on
every branch that merges main fails. Nothing can merge until it is fixed.

## What Changes

- Rename `backend/src/main/resources/db/migration/V153__cap_api_token_expiry.sql` (HEL-1858, the later merge) to
  `V154__cap_api_token_expiry.sql` with `git mv`, content byte-identical. `V153__oauth_states_binding_and_pkce.sql`
  (merged first) keeps V153.
- Update the one live reference to the renamed migration's version: CLAUDE.md's `/api/tokens` line ("migration V153
  capped every existing PAT") becomes V154. `OAuthStateRepository.scala`'s "V153" names the OAuth migration and stays.
- No behavior change: neither migration has run in prod (neither change is released), so a renumber is safe.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. A file rename and a doc line; no requirement changes (`skip_specs: true`).

## Non-goals

- A merge-time duplicate-migration-version guard (raised as a follow-up candidate, not built here).
- Any change to either migration's SQL, to the API token cap behavior, or to the OAuth binding.
- Editing archived OpenSpec changes, which are history.
- Touching the shared dev DB `helio` (read-only check at most).

## Impact

- `backend/src/main/resources/db/migration/` (one rename), `CLAUDE.md` (one line).
- Any database that already applied the HEL-1858 file as V153 would see a checksum/version mismatch; none should
  exist (prod has run neither, the shared dev DB is reported at V146). Lane DBs from HEL-1857/HEL-1858 are disposable.
