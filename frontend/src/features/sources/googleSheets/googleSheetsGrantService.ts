// HEL-514 D6: the Google Sheets grant routes (HEL-492): status, start (the consent url) and disconnect.

import { isAxiosError } from "axios";

import { httpClient } from "../../../services/httpClient";

export interface GoogleSheetsGrantStatus {
  connected: boolean;
  scopes?: string[];
  grantedAt?: string;
  updatedAt?: string;
}

/** `unavailable`: the server answered `503 GOOGLE_SHEETS_UNAVAILABLE` (the flow is not configured). `other`: anything else. The error
 *  carries no server text: the UI shows its own curated wording. */
export class GoogleSheetsGrantStartError extends Error {
  constructor(readonly reason: "unavailable" | "other") {
    super(
      reason === "unavailable"
        ? "Google Sheets is not available yet."
        : "Could not start the Google connection.",
    );
    this.name = "GoogleSheetsGrantStartError";
  }
}

export async function getGoogleSheetsGrantStatus(): Promise<GoogleSheetsGrantStatus> {
  const response = await httpClient.get<GoogleSheetsGrantStatus>("/api/google-sheets/oauth");
  return response.data;
}

const GOOGLE_CONSENT_PREFIX = "https://accounts.google.com/";

/** The consent url to send the browser to: the `authorizationUrl` of the start answer
 *  (schemas/auth/google-oauth-start-response.schema.json). Anything but a Google consent url is a failed start, so nothing navigates. */
export async function startGoogleSheetsGrant(): Promise<string> {
  try {
    const response = await httpClient.post<{ authorizationUrl?: unknown }>(
      "/api/google-sheets/oauth/start",
    );
    const url = response?.data?.authorizationUrl;
    if (typeof url !== "string" || !url.startsWith(GOOGLE_CONSENT_PREFIX)) {
      throw new GoogleSheetsGrantStartError("other");
    }
    return url;
  } catch (err) {
    if (err instanceof GoogleSheetsGrantStartError) throw err;
    const data = isAxiosError(err)
      ? (err.response?.data as { code?: unknown } | undefined)
      : undefined;
    const unavailable =
      isAxiosError(err) &&
      err.response?.status === 503 &&
      data?.code === "GOOGLE_SHEETS_UNAVAILABLE";
    throw new GoogleSheetsGrantStartError(unavailable ? "unavailable" : "other");
  }
}

/** Helio's copy is gone once this resolves. `false`: Google did not confirm that its access ended too, which the server says with a `200`
 *  body (schemas/auth/google-sheets-disconnect-response.schema.json); it answers `204` otherwise. */
export async function disconnectGoogleSheetsGrant(): Promise<boolean> {
  const response = await httpClient.delete<{ endedAtGoogle?: unknown }>("/api/google-sheets/oauth");
  return response?.data?.endedAtGoogle !== false;
}
