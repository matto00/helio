import type { DataSource, GcsSourceConfigBody, InferredField } from "../types/dataSource";
import { httpClient } from "../../../services/httpClient";
import { withSourceColumns } from "./createEnvelope";

// HEL-564: the Google Cloud Storage requests. The service-account key travels in `config.serviceAccountKey` on each of these
// requests (write-only: no response ever carries it), so the form clears it after a save. The connection test is
// `testConnection("gcs", config)` in dataSourceServiceCreate.ts (metadata only: it reads no object body).

interface CreateGcsResponse {
  source: DataSource;
  /** Present when the first read succeeded (HEL-2240). */
  inferredSchema?: { fields: InferredField[] };
  fetchError: string | null;
  /** HEL-861: set when the object holds more rows than a run reads; absent otherwise (never null). */
  rowCapNotice?: string;
}

interface InferGcsResponse {
  fields: InferredField[];
}

export async function inferGcsSource(config: GcsSourceConfigBody): Promise<InferredField[]> {
  const response = await httpClient.post<InferGcsResponse>("/api/sources/infer", {
    type: "gcs",
    config,
  });
  return response.data.fields;
}

export async function createGcsSource(
  name: string,
  config: GcsSourceConfigBody,
): Promise<CreateGcsResponse> {
  const response = await httpClient.post<CreateGcsResponse>("/api/sources", {
    name,
    type: "gcs",
    config,
  });
  return withSourceColumns(response.data);
}
