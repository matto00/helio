// HEL-604: the incoming webhook requests. A push source has nothing to infer, test or refresh. The token a create answers is returned to
// the caller and kept nowhere else: it must never reach Redux, storage or a log.

import { httpClient } from "../../../services/httpClient";
import type { DataSource } from "../types/dataSource";
import type {
  WebhookService,
  WebhookSigningSecretStored,
  WebhookTokenCreated,
  WebhookTokenStatus,
} from "../types/webhookSourceConfig";

export async function createWebhookSource(
  name: string,
  rootSelector?: string,
  service?: WebhookService,
): Promise<{ source: DataSource }> {
  const response = await httpClient.post<{ source: DataSource }>("/api/sources", {
    name,
    type: "webhook",
    config: { ...(rootSelector ? { rootSelector } : {}), ...(service ? { service } : {}) },
  });
  return response.data;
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
