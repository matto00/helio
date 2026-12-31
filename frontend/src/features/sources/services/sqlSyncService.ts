// HEL-2279: the state of an incremental SQL source and "start over". Both are the owner's only.

import { httpClient } from "../../../services/httpClient";
import type { SqlSyncState } from "../types/sqlSync";

export async function fetchSqlSyncState(sourceId: string): Promise<SqlSyncState> {
  const response = await httpClient.get<SqlSyncState>(`/api/sources/${sourceId}/sync-state`);
  return response.data;
}

export async function startSqlSourceOver(sourceId: string): Promise<void> {
  await httpClient.delete(`/api/sources/${sourceId}/stored-rows`);
}
