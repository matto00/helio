// HEL-2181: the connector brands the Add source picker shows as tiles (wire shape of GET /api/connector-brands,
// schemas/sources/connector-brand-response.schema.json). `FALLBACK_CONNECTOR_BRANDS` is what the picker renders before
// the list loads and when the fetch fails, so it never renders empty; `connectorBrands.test.ts` pins it to
// shared-test-fixtures/connector-brands/brands.json, the same file the backend route test pins the server to.

export type ConnectorTransport = "http" | "sql" | "file" | "manual" | "object_storage";

export interface ConnectorBrand {
  id: string;
  displayName: string;
  /** The source kind a tile creates. */
  kind: string;
  transport: ConnectorTransport;
  authTypes: string[];
  icon: { type: "generic" | "logo"; key: string };
  defaultBaseUrl?: string;
  /** HEL-514: the OAuth provider a connector of this brand signs in through (`google_sheets`); absent for every other brand. */
  oauthProvider?: string;
}

function generic(
  kind: string,
  displayName: string,
  transport: ConnectorTransport,
  authTypes: string[],
  iconKey: string,
): ConnectorBrand {
  return {
    id: kind,
    displayName,
    kind,
    transport,
    authTypes,
    icon: { type: "generic", key: iconKey },
  };
}

export const FALLBACK_CONNECTOR_BRANDS: readonly ConnectorBrand[] = [
  generic("rest_api", "REST API", "http", ["none", "bearer", "api_key"], "globe"),
  generic("csv", "CSV File", "file", ["none"], "file-spreadsheet"),
  generic("dataset", "Manual", "manual", ["none"], "table"),
  generic("sql", "SQL Database", "sql", ["basic"], "database"),
  generic("text", "Text/Markdown", "file", ["none"], "file-text"),
  generic("pdf", "PDF", "file", ["none"], "file"),
  generic("image", "Image", "file", ["none"], "image"),
  generic("bigquery", "Google BigQuery", "http", ["service_account"], "warehouse"),
  // HEL-564: nor Google Cloud Storage (flag `gcsSource`): it appears only when the server's list returns it.
  // HEL-568: nor Amazon S3 (flag `s3Source`), for the same reason.
  // HEL-2216: no named brand here. The fallback is what shows before (or without) the server's list, and a feature-gated brand (Google
  // Sheets) must not flash for a user the flag is off for; it appears only when `GET /api/connector-brands` returns it.
];
