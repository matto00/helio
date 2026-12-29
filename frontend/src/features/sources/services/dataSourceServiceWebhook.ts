// HEL-604: the incoming webhook requests. A push source has nothing to infer, test or refresh. The token a create answers is returned to
// the caller and kept nowhere else: it must never reach Redux, storage or a log.

import { httpClient } from "../../../services/httpClient";
import type { DataSource } from "../types/dataSource";
import type {
  WebhookRowKey,
  WebhookService,
  WebhookSigningSecretStored,
  WebhookSyncMode,
  WebhookTokenCreated,
  WebhookTokenStatus,
} from "../types/webhookSourceConfig";

/** HEL-609: the duplicate settings of a source that adds rows. `null` removes the key. */
export interface WebhookDedupeSettings {
  rowKey: WebhookRowKey | null;
  skipRepeatedDeliveries: boolean;
}

export async function createWebhookSource(
  name: string,
  rootSelector?: string,
  syncMode?: WebhookSyncMode,
  service?: WebhookService,
  settings?: Partial<WebhookDedupeSettings>,
): Promise<{ source: DataSource }> {
  const response = await httpClient.post<{ source: DataSource }>("/api/sources", {
    name,
    type: "webhook",
    config: {
      ...(rootSelector ? { rootSelector } : {}),
      ...(syncMode ? { syncMode } : {}),
      ...(service ? { service } : {}),
      ...(settings?.rowKey ? { rowKey: settings.rowKey } : {}),
      ...(settings?.skipRepeatedDeliveries ? { skipRepeatedDeliveries: true } : {}),
    },
  });
  return response.data;
}

/** HEL-606: switches what a delivery does to the stored rows. It changes no stored row. */
export async function switchWebhookSyncMode(
  sourceId: string,
  syncMode: WebhookSyncMode,
): Promise<void> {
  await httpClient.patch(`/api/data-sources/${sourceId}`, { config: { syncMode } });
}

/** HEL-609: sets, changes and removes the row key and the skip setting. It removes no stored row. */
export async function saveWebhookDedupeSettings(
  sourceId: string,
  settings: WebhookDedupeSettings,
): Promise<void> {
  await httpClient.patch(`/api/data-sources/${sourceId}`, { config: settings });
}

/** Sets a signed source's secret, replacing (and stopping) any earlier one. `secret` is the pasted value; without
 *  it Helio makes one and answers it once. The value is sent and kept nowhere else. */
export async function setWebhookSigningSecret(
  sourceId: string,
  secret?: string,
): Promise<WebhookSigningSecretStored> {
  const response = await httpClient.post<WebhookSigningSecretStored>(
    `/api/data-sources/${sourceId}/signing-secret`,
    secret === undefined ? undefined : { secret },
  );
  return response.data;
}

export async function removeWebhookSigningSecret(sourceId: string): Promise<void> {
  await httpClient.delete(`/api/data-sources/${sourceId}/signing-secret`);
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
