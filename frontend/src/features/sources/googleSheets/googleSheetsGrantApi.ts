// HEL-2293: the one `useOAuthGrant` wiring for Google Sheets, shared by the Add source form, a source's page and Settings. The calls are read
// through the service module at call time.

import type { OAuthGrantApi } from "../oauthGrant/useOAuthGrant";
import { redirectToGoogle } from "./externalRedirect";
import {
  GoogleSheetsGrantStartError,
  disconnectGoogleSheetsGrant,
  getGoogleSheetsGrantStatus,
  startGoogleSheetsGrant,
  type GoogleSheetsGrantStatus,
} from "./googleSheetsGrantService";

export const GOOGLE_SHEETS_GRANT_API: OAuthGrantApi<GoogleSheetsGrantStatus> = {
  getStatus: () => getGoogleSheetsGrantStatus(),
  start: () => startGoogleSheetsGrant(),
  disconnect: () => disconnectGoogleSheetsGrant(),
  redirect: (url) => redirectToGoogle(url),
  isUnavailable: (err) =>
    err instanceof GoogleSheetsGrantStartError && err.reason === "unavailable",
  startFailedMessage: "Could not start the Google connection. Try again.",
  disconnectFailedMessage: "Could not disconnect Google Sheets. Try again.",
};
