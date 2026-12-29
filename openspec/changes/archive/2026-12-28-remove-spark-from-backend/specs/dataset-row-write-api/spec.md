## MODIFIED Requirements

### Requirement: Row listing runs under the caller's own RLS-scoped database context
`GET /api/data-sources/:id/rows` SHALL read `dataset_rows` under the requesting caller's own
row-level-security-scoped database context, never the privileged/system database pool used
internally by `readDatasetRows` for the pipeline engine and preview call sites.
Access to another owner's rows SHALL be denied by Postgres row-level security itself, not solely by
an application-level ownership check.

#### Scenario: A non-superuser, non-BYPASSRLS role cannot read another owner's rows through this route
- **WHEN** `GET /api/data-sources/:id/rows` is called by an authenticated caller for a source id
  owned by a different user, using a database role that is not a superuser and does not have
  `BYPASSRLS`
- **THEN** the response is the same not-found shape as any other unauthorized/nonexistent source
  (the request never reaches `dataset_rows` in this path — the source-level ACL/existence check
  rejects it first); AND, independently, a direct read of `dataset_rows` for that source id under the
  same non-superuser, non-BYPASSRLS role and a different owner is itself denied by the
  `dataset_rows_owner` row-level security policy (V106), never solely by an application-level owner
  filter — see the `row-listing-api` change's design.md (D7) and its RLS test task (tasks.md 4.4)
  for how both layers are verified independently

### Requirement: Row listing does not modify readDatasetRows or its existing callers
`GET /api/data-sources/:id/rows` SHALL be implemented as a new, additive read path. It SHALL NOT
change `readDatasetRows`'s method signature, response shape, or the behavior of any of its existing
callers (the in-process pipeline engine and dataset preview).

#### Scenario: Existing readDatasetRows consumers are unaffected
- **WHEN** the pipeline engine or preview code path reads a dataset source's rows
  after this change ships
- **THEN** they continue to receive exactly the `{columns, rows}` shape `readDatasetRows` already
  returned before this change, unchanged
