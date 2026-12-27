// HEL-514 D6: the user's Google Sheets grant as the UI sees it, on the shared `useOAuthGrant`.

import { useOAuthGrant, type OAuthGrant, type OAuthGrantState } from "../oauthGrant/useOAuthGrant";
import {
  GoogleSheetsGrantStartError,
  disconnectGoogleSheetsGrant,
  getGoogleSheetsGrantStatus,
  startGoogleSheetsGrant,
  type GoogleSheetsGrantStatus,
} from "./googleSheetsGrantService";
import { redirectToGoogle } from "./externalRedirect";

export type GoogleSheetsGrantState = OAuthGrantState;

export const START_FAILED_MESSAGE = "Could not start the Google connection. Try again.";
export const DISCONNECT_FAILED_MESSAGE = "Could not disconnect Google Sheets. Try again.";

export type GoogleSheetsGrant = OAuthGrant<GoogleSheetsGrantStatus>;

export function useGoogleSheetsGrant(): GoogleSheetsGrant {
  return useOAuthGrant<GoogleSheetsGrantStatus>({
    getStatus: getGoogleSheetsGrantStatus,
    start: startGoogleSheetsGrant,
    disconnect: disconnectGoogleSheetsGrant,
    redirect: redirectToGoogle,
    isUnavailable: (err) =>
      err instanceof GoogleSheetsGrantStartError && err.reason === "unavailable",
    startFailedMessage: START_FAILED_MESSAGE,
    disconnectFailedMessage: DISCONNECT_FAILED_MESSAGE,
  });
}
