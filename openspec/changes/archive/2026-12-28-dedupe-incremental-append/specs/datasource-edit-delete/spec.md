## MODIFIED Requirements

### Requirement: Backend PATCH /api/data-sources/:id renames a DataSource
The backend SHALL expose `PATCH /api/data-sources/:id` accepting an optional `name` and, for `rest_api` and `sql`
sources, an optional `config` merge-patch (see the `source-config-edit` capability), and for a `webhook` source a `config`
holding only `syncMode`, `rowKey` and `skipRepeatedDeliveries` (see `incremental-source-sync` and `incremental-append-dedupe`). A body with only `name` SHALL update
the DataSource name and return 200 with the updated DataSource. ACL rules (owner-only) SHALL apply. A missing or unknown
id, and a source the caller does not own, SHALL return the same 404.

#### Scenario: Rename succeeds
- **WHEN** PATCH /api/data-sources/:id is called with a valid name
- **THEN** the response is 200 with the updated DataSource including the new name

#### Scenario: Rename non-existent source returns 404
- **WHEN** PATCH /api/data-sources/:id is called with an unknown id
- **THEN** the response is 404

#### Scenario: Rename with empty name is rejected
- **WHEN** PATCH /api/data-sources/:id is called with an empty string name
- **THEN** the response is 400 with a descriptive error message

#### Scenario: Name and config together
- **WHEN** the owner PATCHes a REST source with a new `name` and `config: {rowCap: 2000}`
- **THEN** both are stored and the response has the create response shape with the renamed source
