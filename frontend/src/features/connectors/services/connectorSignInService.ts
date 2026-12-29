// HEL-2275: the routes of a connector owner's sign-in at its provider.

import { isAxiosError } from "axios";

import { httpClient } from "../../../services/httpClient";
import { providerRedirectTarget } from "../providerRedirect";
import type { Connector } from "../types/connector";

/** `null` on a server that is not set up for signing in (`503 SIGN_IN_UNAVAILABLE`). */
export async function getRedirectAddress(): Promise<string | null> {
  try {
    const response = await httpClient.get<{ redirectAddress: string }>(
      "/api/connectors/oauth/redirect-address",
    );
    return response.data.redirectAddress;
  } catch (error) {
    if (isAxiosError(error) && error.response?.status === 503) return null;
    throw error;
  }
}

export async function getConnector(id: string): Promise<Connector> {
  const response = await httpClient.get<Connector>(`/api/connectors/${id}`);
  return response.data;
}

/** Answers where the browser goes to sign in. */
export async function startSignIn(id: string): Promise<string> {
  const response = await httpClient.post<{ authorizationUrl: string }>(
    `/api/connectors/${id}/oauth/start`,
  );
  return response.data.authorizationUrl;
}

export async function disconnectSignIn(id: string): Promise<void> {
  await httpClient.delete(`/api/connectors/${id}/oauth`);
}

/** `false`: the address is not one the app follows, and the browser stays. */
export function redirectToProvider(url: string): boolean {
  const target = providerRedirectTarget(url);
  if (target === null) return false;
  window.location.assign(target);
  return true;
}
