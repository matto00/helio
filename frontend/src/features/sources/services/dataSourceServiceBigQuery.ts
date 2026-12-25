import type { BigQuerySourceConfigBody, DataSource, InferredField } from "../types/dataSource";
import { httpClient } from "../../../services/httpClient";
import { withSourceColumns } from "./createEnvelope";

// HEL-527: the BigQuery requests. The service-account key travels in `config.serviceAccountKey` on each of these
// requests (write-only: no response ever carries it), so the form clears it after a save. The connection test is
// `testConnection("bigquery", config)` in dataSourceServiceCreate.ts (a dry run, which bills nothing).

interface CreateBigQueryResponse {
  source: DataSource;
  /** Present when the first read succeeded (HEL-2240). */
  inferredSchema?: { fields: InferredField[] };
  fetchError: string | null;
  /** HEL-861: set when the source holds more rows than a run reads; absent otherwise (never null). */
  rowCapNotice?: string;
}

interface InferBigQueryResponse {
  fields: InferredField[];
}

export async function inferBigQuerySource(
  config: BigQuerySourceConfigBody,
): Promise<InferredField[]> {
  const response = await httpClient.post<InferBigQueryResponse>("/api/sources/infer", {
    type: "bigquery",
    config,
  });
  return response.data.fields;
}

export async function createBigQuerySource(
  name: string,
  config: BigQuerySourceConfigBody,
): Promise<CreateBigQueryResponse> {
  const response = await httpClient.post<CreateBigQueryResponse>("/api/sources", {
    name,
    type: "bigquery",
    config,
  });
  return withSourceColumns(response.data);
}
