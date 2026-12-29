// HEL-2293: what each provider of Settings > Connected accounts brings: its grant calls and its texts.

import { GOOGLE_SHEETS_GRANT_API } from "../../sources/googleSheets/googleSheetsGrantApi";
import type { GoogleSheetsGrantStatus } from "../../sources/googleSheets/googleSheetsGrantService";
import type { OAuthGrantApi, OAuthGrantStatus } from "../../sources/oauthGrant/useOAuthGrant";
import { TWITCH_DISCONNECT_EFFECT } from "../../sources/twitch/twitchDisconnectText";
import { TWITCH_GRANT_API } from "../../sources/twitch/twitchGrantApi";
import type { TwitchGrantStatus } from "../../sources/twitch/twitchGrantService";

export interface AccountProvider<S extends OAuthGrantStatus> {
  /** "Twitch", "Google Sheets". */
  product: string;
  flag: string;
  api: OAuthGrantApi<S>;
  /** What a `403` to the status stands for: an older backend refuses it while the flag is off, and there is nothing to show then. */
  none: S;
  hasGrant: (details: S) => boolean;
  statusText: (details: S) => string;
  /** What disconnecting does, said before the button. */
  effect: string;
  /** Where to reconnect, while the flag is on; null when nothing needs it. */
  reconnectHint: (details: S) => string | null;
}

export const TWITCH_ACCOUNT: AccountProvider<TwitchGrantStatus> = {
  product: "Twitch",
  flag: "twitchSource",
  api: TWITCH_GRANT_API,
  none: { connected: false, reconnectNeeded: false },
  hasGrant: (grant) => grant.connected || grant.reconnectNeeded,
  statusText: (grant) =>
    grant.reconnectNeeded
      ? `Access for ${grant.login} was revoked or expired.`
      : `Connected as ${grant.login}.`,
  effect: TWITCH_DISCONNECT_EFFECT,
  reconnectHint: (grant) =>
    grant.reconnectNeeded
      ? "You can reconnect on the page of a Twitch source, or in Add source."
      : null,
};

export const GOOGLE_SHEETS_ACCOUNT: AccountProvider<GoogleSheetsGrantStatus> = {
  product: "Google Sheets",
  flag: "googleSheets",
  api: GOOGLE_SHEETS_GRANT_API,
  none: { connected: false },
  hasGrant: (grant) => grant.connected,
  statusText: () => "Google Sheets is connected.",
  effect:
    "Disconnecting removes Helio's access to your Google Sheets. Your Google Sheets sources stay, but they can't be read until you connect Google Sheets again. Rows already saved stay until you delete the pipeline or dataset that holds them.",
  // A revoked Google grant is removed, so no grant here ever waits for a reconnect.
  reconnectHint: () => null,
};
