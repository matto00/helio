// HEL-514 D6: the user's Google Sheets grant as the UI sees it, on the shared `useOAuthGrant`.

import { useOAuthGrant, type OAuthGrant, type OAuthGrantState } from "../oauthGrant/useOAuthGrant";
import { GOOGLE_SHEETS_GRANT_API } from "./googleSheetsGrantApi";
import type { GoogleSheetsGrantStatus } from "./googleSheetsGrantService";

export type GoogleSheetsGrantState = OAuthGrantState;

export type GoogleSheetsGrant = OAuthGrant<GoogleSheetsGrantStatus>;

export function useGoogleSheetsGrant(): GoogleSheetsGrant {
  return useOAuthGrant(GOOGLE_SHEETS_GRANT_API);
}
