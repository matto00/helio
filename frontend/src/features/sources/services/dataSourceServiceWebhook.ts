// HEL-604: the incoming webhook requests. A push source has nothing to infer, test or refresh. The token a create answers is returned to
// the caller and kept nowhere else: it must never reach Redux, storage or a log.

import { httpClient } from "../../../services/httpClient";
import type { DataSource } from "../types/dataSource";
import type {
  WebhookSyncMode,
  WebhookTokenCreated,
  WebhookTokenStatus,
} from "../types/webhookSourceConfig";

export async function createWebhookSource(
  name: string,
  rootSelector?: string,
  syncMode?: WebhookSyncMode,
): Promise<{ source: DataSource }> {
  const response = await httpClient.post<{ source: DataSource }>("/api/sources", {
    name,
    type: "webhook",
    config: { ...(rootSelector ? { rootSelector } : {}), ...(syncMode ? { syncMode } : {}) },
  });
  return response.data;
}

/** HEL-606: the one editable setting of a webhook source. It changes no stored row. */
export async function switchWebhookSyncMode(
  sourceId: string,
  syncMode: WebhookSyncMode,
): Promise<void> {
  await httpClient.patch(`/api/data-sources/${sourceId}`, { config: { syncMode } });
}

export async function fetchWebhookTokenStatus(sourceId: string): Promise<WebhookTokenStatus> {
  const response = await httpClient.get<WebhookTokenStatus>(
    `/api/data-sources/${sourceId}/ingest-token`,
  );
  return response.data;
}

/** Creates the source's token, replacing (and stopping) any earlier one. */
export async function createWebhookToken(sourceId: string): Promise<WebhookTokenCreated> {
  const response = await httpClient.post<WebhookTokenCreated>(
    `/api/data-sources/${sourceId}/ingest-token`,
  );
  return response.data;
}

export async function revokeWebhookToken(sourceId: string): Promise<void> {
  await httpClient.delete(`/api/data-sources/${sourceId}/ingest-token`);
}
