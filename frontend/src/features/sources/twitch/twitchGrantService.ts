// HEL-2257: the Twitch grant routes: status, start (the consent url) and disconnect.

import { isAxiosError } from "axios";

import { httpClient } from "../../../services/httpClient";

export interface TwitchGrantStatus {
  connected: boolean;
  /** The stored grant no longer works; `login` still says which account it was. */
  reconnectNeeded: boolean;
  login?: string;
  scopes?: string[];
  connectedAt?: string;
  /** The channel's Twitch id, present with `login`; absent from an older backend. */
  broadcasterId?: string;
}

/** `unavailable`: the server answered `503 TWITCH_UNAVAILABLE`. The error carries no server text. */
export class TwitchGrantStartError extends Error {
  constructor(readonly reason: "unavailable" | "other") {
    super(
      reason === "unavailable"
        ? "Twitch is not available yet."
        : "Could not start the Twitch connection.",
    );
    this.name = "TwitchGrantStartError";
  }
}

export async function getTwitchGrantStatus(): Promise<TwitchGrantStatus> {
  const response = await httpClient.get<TwitchGrantStatus>("/api/twitch/oauth");
  return response.data;
}

const TWITCH_CONSENT_PREFIX = "https://id.twitch.tv/";

/** The consent url to send the browser to. Anything but a Twitch url is a failed start, so nothing navigates. */
export async function startTwitchGrant(): Promise<string> {
  try {
    const response = await httpClient.post<{ authorizationUrl?: unknown }>(
      "/api/twitch/oauth/start",
    );
    const url = response?.data?.authorizationUrl;
    if (typeof url !== "string" || !url.startsWith(TWITCH_CONSENT_PREFIX)) {
      throw new TwitchGrantStartError("other");
    }
    return url;
  } catch (err) {
    if (err instanceof TwitchGrantStartError) throw err;
    const data = isAxiosError(err)
      ? (err.response?.data as { code?: unknown } | undefined)
      : undefined;
    const unavailable =
      isAxiosError(err) && err.response?.status === 503 && data?.code === "TWITCH_UNAVAILABLE";
    throw new TwitchGrantStartError(unavailable ? "unavailable" : "other");
  }
}

export async function disconnectTwitchGrant(): Promise<void> {
  await httpClient.delete("/api/twitch/oauth");
}
