# HEL-1991: Main is red: two V153 migrations (OAuth binding and API token expiry cap)

## Description

HEL-1857 (matto00/helio#1390, d897332a8) and HEL-1858 (matto00/helio#1389, 3a4d75ab3) each merged a Flyway
migration numbered V153:

- `V153__oauth_states_binding_and_pkce.sql` (HEL-1857, merged first)
- `V153__cap_api_token_expiry.sql` (HEL-1858, merged second)

Flyway refuses to boot with `Found more than one migration with version 153`. Every backend and e2e job fails on
main (CI run 47652641873) and on any branch that merges main. Neither change is released, so prod has run neither
migration.

## Acceptance criteria

- [ ] Exactly one V153 on main. The later merge, `V153__cap_api_token_expiry.sql`, becomes the next free version
  (V154 unless main has moved), with its content unchanged.
- [ ] Every reference to the renamed migration (CLAUDE.md, comments, specs, docs) names the new version. Archived
  OpenSpec changes stay as history.
- [ ] A fresh database migrates cleanly through both, and the HEL-1858 cap still works as a role that does not
  bypass row-level security (the V117 bracket).
- [ ] Main CI is green.

## Agent notes

- Nobody should have applied either V153 to a shared database yet. If the shared dev DB `helio` has a V153 row in
  `flyway_schema_history`, report it and do not repair it by hand.
- Why it happened: each lane took "the next free V from origin/main" before the other merged, and nothing re-checked
  migration versions at merge time. A merge-time guard is a possible follow-up (raise in follow-up triage, do not
  build here).
