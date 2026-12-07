## Why

A SQL source's database password and rows can cross the internet in cleartext (MySQL `useSSL=false`) or reach an
impostor server (Postgres driver default `sslmode=prefer`, never verified). Found in the 2026-11-24 security review.

## What Changes

- New optional SQL source config key `tlsMode`: `verify` (default when absent) or `insecure`.
- `verify`: Postgres `sslmode=verify-full` against the JVM default trust store; MySQL `sslMode=VERIFY_IDENTITY`,
  without `allowPublicKeyRetrieval`. A server with no TLS, an untrusted certificate or a hostname mismatch is refused.
- `insecure`: encrypt if the server offers TLS, never verify (Postgres `prefer`, MySQL `PREFERRED`). **Behaviour change
  for MySQL**: today's plaintext becomes opportunistic encryption; a MySQL server without TLS still connects.
- A TLS verification failure surfaces a curated, value-free message naming the `tlsMode: insecure` opt-out.
- The owner sets `tlsMode` at create (UI, `POST /api/sources`, inline pipeline roots, helio-mcp
  `create_sql_data_source`) and edits it later via config `PATCH` (the one editable connection field). Grantees cannot.
- A warning ("TLS verification is off: this database's password and data can be read or changed in transit.") on the
  SQL create form, the source settings, and helio-mcp create/list output for every `insecure` source.
- Owner ruling 2026-12-07 (grandfather-flagged): a Flyway migration writes `tlsMode: "insecure"` onto every existing
  SQL source, so nothing breaks; new sources default to `verify`.
- `tlsMode` joins the SQL pool fingerprint, so a pool opened under one mode is never reused under another.

## Capabilities

### New Capabilities

- `sql-connection-tls`: TLS mode of SQL source connections, its default, opt-out, warning surfaces, failure message
  and the grandfathering of existing sources.

### Modified Capabilities

- `source-config-edit`: `tlsMode` becomes an editable SQL key; changing it does not re-infer; the SQL settings form
  edits it.
- `sql-connection-pooling`: the pool fingerprint includes the TLS mode.

## Non-goals

- A per-source CA certificate (owner ruled it a follow-up; raised at Delivery triage).
- Any change to the HEL-1987 rows pool, HEL-2000's direct-caller claim, or the assistant tool executor/system prompt
  (HEL-1862).
- Helio's own database connection (`DATABASE_URL`).

## Impact

Backend: `SqlConnectorDriver` (URL/properties), a new TLS helper, `SqlPoolRegistry.fingerprint`, SQL config payload,
codec and validation, `SourceConfigEditService`, error mapping, one Flyway migration. Frontend: SQL create tab and
settings form, data source types. helio-mcp: `create_sql_data_source`, `update_data_source`, `create_pipeline` inline SQL roots, source list output. Schemas:
`data-source`, `create-pipeline-request`, `pipeline-proposal`, `patch-data-source-request`. `CLAUDE.md` source docs.
