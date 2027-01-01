import { httpClient } from "../../../services/httpClient";
import type { AlertClaim, AlertInboxList, AlertInboxStatus } from "../types/alert";

export async function fetchAlertStatus(since: string | null): Promise<AlertInboxStatus> {
  const response = await httpClient.get<AlertInboxStatus>("/api/alert-inbox/status", {
    params: since === null ? undefined : { since },
  });
  return response.data;
}

export async function fetchAlerts(before: string | null): Promise<AlertInboxList> {
  const response = await httpClient.get<AlertInboxList>("/api/alert-inbox", {
    params: before === null ? undefined : { before },
  });
  return response.data;
}

export async function announceAlerts(since: string): Promise<AlertClaim> {
  const response = await httpClient.post<AlertClaim>("/api/alert-inbox/announce", { since });
  return response.data;
}

export async function markAlertRead(eventId: string): Promise<AlertInboxStatus> {
  const response = await httpClient.post<AlertInboxStatus>(
    `/api/alert-inbox/${encodeURIComponent(eventId)}/read`,
  );
  return response.data;
}

export async function dismissAlert(eventId: string): Promise<AlertInboxStatus> {
  const response = await httpClient.post<AlertInboxStatus>(
    `/api/alert-inbox/${encodeURIComponent(eventId)}/dismiss`,
  );
  return response.data;
}

export async function markAllAlertsRead(upTo: string): Promise<AlertInboxStatus> {
  const response = await httpClient.post<AlertInboxStatus>("/api/alert-inbox/read-all", { upTo });
  return response.data;
}
