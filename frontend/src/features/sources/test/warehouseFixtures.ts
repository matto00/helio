// HEL-2321: a saved BigQuery query source, a BigQuery table source and a Snowflake source, for the edit-settings tests.

import type { BigQuerySource, SnowflakeSource, SourceReferenceSummary } from "../types/dataSource";

const base = {
  createdAt: "2026-05-01T00:00:00Z",
  updatedAt: "2026-05-01T00:00:00Z",
  inferredSchema: [{ name: "name", displayName: "name", dataType: "string", nullable: true }],
};
const key = { clientEmail: "sa@my-project.iam.gserviceaccount.com", hasServiceAccountKey: true };

export const bqQuery = {
  ...base,
  id: "src-bq",
  name: "Events",
  type: "bigquery",
  config: { projectId: "my-project", location: "EU", query: "SELECT 1", rowCap: 100, ...key },
} as BigQuerySource;

export const bqTable = {
  ...base,
  id: "src-bqt",
  name: "Events table",
  type: "bigquery",
  config: { projectId: "my-project", dataset: "ds", table: "events", ...key },
} as BigQuerySource;

export const snowflake = {
  ...base,
  id: "src-sf",
  name: "Orders",
  type: "snowflake",
  config: {
    account: "myorg-account1",
    user: "helio_svc",
    warehouse: "WH",
    role: "READER",
    database: "SALES",
    query: "SELECT 2",
    authMethod: "key_pair",
    hasPrivateKey: true,
    keyFingerprint: "SHA256:abc",
  },
} as SnowflakeSource;

/** `patchSourceConfig`'s answer when BigQuery described the source: the columns are in `inferredSchema`, and (put back by the service,
 *  since the wire's `source.inferredSchema` is then empty) on the source. */
export const described = <T extends BigQuerySource>(source: T) => ({
  source,
  inferredSchema: { fields: source.inferredSchema },
});

export function references(sourceId: string): Record<string, SourceReferenceSummary> {
  return {
    [sourceId]: {
      sourceId,
      pipelines: [{ id: "p1", name: "P", references: ["root"] }],
      panels: [],
      hiddenPipelineCount: 1,
      hiddenPanelCount: 0,
    },
  };
}
