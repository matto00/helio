import { httpClient } from "../../../services/httpClient";
import type { PipelineRunRecord } from "../types/pipelineStep";
import { normalizeRunRecord } from "./pipelineService";

/** HEL-1643: ONE run's persisted record by id (`GET .../run-history/:runId`, HEL-1939) -- what the run-status
 *  hook reads on a reconnect to learn whether the watched run finished while the stream was down. A `404`
 *  (unknown or inaccessible run) rejects like any failed request. */
export async function fetchRunRecord(
  pipelineId: string,
  runId: string,
): Promise<PipelineRunRecord> {
  const response = await httpClient.get<PipelineRunRecord>(
    `/api/pipelines/${pipelineId}/run-history/${runId}`,
  );
  return normalizeRunRecord(response.data);
}
