// HEL-1864: the one warning shown wherever a SQL source's TLS verification is off (create form, settings form, detail panel).
// Pinned against shared-test-fixtures/sql-tls/warning.json, which helio-mcp's own constant is pinned against too.

export const SQL_TLS_WARNING =
  "TLS verification is off: this database's password and data can be read or changed in transit.";
