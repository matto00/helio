import type { DataSource, InferredField, SnowflakeSourceConfigBody } from "../types/dataSource";
import { httpClient } from "../../../services/httpClient";
import { withSourceColumns } from "./createEnvelope";

// HEL-542: the Snowflake requests. The private key travels in `config.privateKey` on each of these requests (write-only: no response ever
// carries it), so the form clears it after a save. The connection test is `testConnection("snowflake", config)` in dataSourceServiceCreate.ts
// (Snowflake compiles the query and does not run it). Inferring asks for no rows.

interface CreateSnowflakeResponse {
  source: DataSource;
  /** Present when the first read succeeded (HEL-2240). */
  inferredSchema?: { fields: InferredField[] };
  fetchError: string | null;
  /** HEL-861: set when the query holds more rows than a run reads; absent otherwise (never null). */
  rowCapNotice?: string;
}

interface InferSnowflakeResponse {
  fields: InferredField[];
}

export async function inferSnowflakeSource(
  config: SnowflakeSourceConfigBody,
): Promise<InferredField[]> {
  const response = await httpClient.post<InferSnowflakeResponse>("/api/sources/infer", {
    type: "snowflake",
    config,
  });
  return response.data.fields;
}

export async function createSnowflakeSource(
  name: string,
  config: SnowflakeSourceConfigBody,
): Promise<CreateSnowflakeResponse> {
  const response = await httpClient.post<CreateSnowflakeResponse>("/api/sources", {
    name,
    type: "snowflake",
    config,
  });
  return withSourceColumns(response.data);
}
