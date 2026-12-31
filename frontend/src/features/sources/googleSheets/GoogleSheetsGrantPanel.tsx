// HEL-514 D6: the grant step of the Google Sheets form, on the shared `OAuthGrantPanel`.

import { OAuthGrantPanel } from "../oauthGrant/OAuthGrantPanel";
import { GOOGLE_SHEETS_DISCONNECT_NOTE } from "./googleSheetsDisconnectText";
import "./GoogleSheetsGrantPanel.css";
import type { GoogleSheetsGrant } from "./useGoogleSheetsGrant";

interface GoogleSheetsGrantPanelProps {
  grant: GoogleSheetsGrant;
  onConnect: () => void;
  /** Also offer Reconnect while connected: a revoked grant still reads `connected`, and its fetchError is the only sign. */
  showReconnect?: boolean;
}

const WORDING = {
  product: "Google Sheets",
  account: "Google",
  connectedText: "Google Sheets is connected.",
  invitation:
    "Connect your Google account so Helio can read the sheet. Helio asks for read-only access.",
  disconnectNote: GOOGLE_SHEETS_DISCONNECT_NOTE,
};

export function GoogleSheetsGrantPanel(props: GoogleSheetsGrantPanelProps) {
  return <OAuthGrantPanel {...props} wording={WORDING} classBase="google-sheets-grant" />;
}
