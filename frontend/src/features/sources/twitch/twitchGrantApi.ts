// HEL-2283: the one `useOAuthGrant` wiring for Twitch, shared by the Add source form, a source's page and Settings. The calls are read
// through the service module at call time.

import type { OAuthGrantApi } from "../oauthGrant/useOAuthGrant";
import { redirectToTwitch } from "./externalRedirect";
import {
  TwitchGrantStartError,
  disconnectTwitchGrant,
  getTwitchGrantStatus,
  startTwitchGrant,
  type TwitchGrantStatus,
} from "./twitchGrantService";

export const TWITCH_GRANT_API: OAuthGrantApi<TwitchGrantStatus> = {
  getStatus: () => getTwitchGrantStatus(),
  start: () => startTwitchGrant(),
  disconnect: () => disconnectTwitchGrant(),
  redirect: (url) => redirectToTwitch(url),
  isUnavailable: (err) => err instanceof TwitchGrantStartError && err.reason === "unavailable",
  startFailedMessage: "Could not start the Twitch connection. Try again.",
  disconnectFailedMessage: "Could not disconnect Twitch. Try again.",
};
