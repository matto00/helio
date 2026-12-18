# HEL-2181: Modular connector pattern with branded connector tiles

## Description

Before building the individual v0.10 connectors, set up one clear, modular pattern for designing connectors, so new ones
are easy to add later. Build each Connectors epic on that pattern.

Matt's words: "establish a clear pattern for designing connectors. I'd like it to ultimately be pretty modular so that we
can add them easily later on."

### Layers

Matt's words: "generalize our connector pattern such that we support different types of underlying connectors, and
individual implementations are a surface that live on top of that. And then sources handle things like data format and
other types of input."

* **Base transports** (for example HTTP, SQL, file or object storage) own auth, retries, rate limits and timeouts.
* **Branded connectors** are a thin layer on top of a transport: config, auth type and logo. Google Sheets would be HTTP
  plus Google OAuth plus its logo. Adding a new SaaS connector should be mostly config.
* **Sources** take the raw response and handle data format, flattening and sync markers. The connector layer should
  leave room to pass a sync marker along, such as a since-date parameter or a cursor.

### Branding

* Branded tiles in the connector picker, the way other apps do (for example the Google Sheets logo on its tile).
* Check each brand's logo usage rules before shipping its logo.
* Generic connectors such as REST and webhooks keep plain icons.

### Order

First item of the Connectors milestone, after the release is cut.

## Acceptance Criteria

Derived from the ticket and the driver brief (owner's words above are binding):

1. The transport / branded-connector / source boundaries are explicit in code and documented in
   `backend/src/main/scala/com/helio/domain/connectors/README.md`, including a step-by-step "how to add a connector"
   path that a later ticket can follow with mostly config.
2. A declarative brand entry exists (id, display name, transport, auth type(s), icon or logo asset, and a record of the
   logo-usage check). REST and SQL (and every other current source kind) get plain icons through the same mechanism.
   No third-party logo ships in this change.
3. The connector picker shows tiles driven by the brand entries, following DESIGN.md: shared components and tokens, both
   themes, keyboard and screen-reader accessible, phone width.
4. A seam exists for a sync marker (since-date or cursor) that HEL-606 can fill. Incremental sync is NOT implemented.
5. The auth vocabulary has a place for an OAuth auth type. OAuth flows are NOT implemented (HEL-595 / HEL-492).
6. Existing REST and SQL connectors and sources keep working with no behaviour change; stored connector rows still load.
7. The design shows concretely how Google Sheets would slot in. Google Sheets, BigQuery, Snowflake, S3 and GCS are NOT
   built here.
8. The agent surface (helio-mcp `list_connector_types` / `create_connector`) and the helio-api-contract skill stay
   accurate for any route or shape change. helio-mcp is not deployed.
