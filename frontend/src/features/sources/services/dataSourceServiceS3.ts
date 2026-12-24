import type { DataSource, S3SourceConfigBody } from "../types/dataSource";
import { httpClient } from "../../../services/httpClient";

// HEL-568: the Amazon S3 requests. The access key id and secret travel in `config` on each of these requests (write-only: no response ever
// carries either), so the form clears them after a save. The connection test is `testConnection("s3", config)` in dataSourceServiceCreate.ts
// (metadata only: it reads no object body).

interface CreateS3Response {
  source: DataSource;
  fetchError: string | null;
  /** HEL-861: set when the object holds more rows than a run reads; absent otherwise (never null). */
  rowCapNotice?: string;
}

export async function createS3Source(
  name: string,
  config: S3SourceConfigBody,
): Promise<CreateS3Response> {
  const response = await httpClient.post<CreateS3Response>("/api/sources", {
    name,
    type: "s3",
    config,
  });
  return response.data;
}
