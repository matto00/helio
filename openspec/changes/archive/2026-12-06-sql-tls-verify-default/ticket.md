# HEL-1864: SQL connectors: TLS with verification by default

## Description

Found in the Nov 24 pre-release security review.

### Why

* `domain/connectors/SqlConnectorDriver.scala:89` hardcodes MySQL `useSSL=false&allowPublicKeyRetrieval=true`. (Now line 81 on main 32b6a5dfc.)
* Postgres (line 87, now 79) falls back to the driver default `sslmode=prefer`, which never verifies the server (inferred).
* Users' database credentials and data can cross the internet in cleartext, or go to an impostor server.

## Acceptance criteria

- [ ] Default is `sslMode=VERIFY_IDENTITY` for MySQL and `sslmode=verify-full` for Postgres.
- [ ] A per-connector opt-out exists, with a visible warning in the UI and in MCP output.
- [ ] Existing connectors are migrated with an owner decision recorded (keep working vs. require TLS).

## Notes

- SQL sources have no Connector row; their connection config lives on the source (`SqlSourceConfig`), so "per-connector" means per SQL source.
- Driver brief (2026-12-06): owner product calls on (1) existing rows, (2) the opt-out's scope/surfaces/wording, (3) what "verify" trusts, are escalated in Planning; recorded answers are appended below once given.

## Owner rulings (2026-12-07, Planning escalation, recorded as escalation.answered)

1. Existing sources: grandfather-flagged. A migration sets every existing SQL source explicitly to `tlsMode: "insecure"`; nothing breaks; each shows the insecure warning; the owner can switch it to verify. New sources default to verify.
2. Opt-out: owner-only-everywhere. Optional `tlsMode` `verify|insecure`, default `verify`; settable at create (UI, `POST /api/sources`, inline pipeline roots, helio-mcp `create_sql_data_source`) and editable later via config PATCH (exception to the create-only connection fields); never by grantees. Warnings on the create form, source settings and MCP output; a curated TLS-failure error naming the opt-out. Wording: "TLS verification is off: this database's password and data can be read or changed in transit." `insecure` = encrypt-if-offered without verification (Postgres `prefer`, MySQL `PREFERRED`); prove a MySQL server without TLS still connects under it.
3. Trust: JVM default trust store only. A per-source CA certificate is a follow-up (raise at Delivery triage).
