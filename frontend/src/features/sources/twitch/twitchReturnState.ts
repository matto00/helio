// HEL-2257: what the Add source flow (HEL-2283: or a source's page) keeps across the round trip to Twitch, and what the user is told when
// they come back. The record itself (shapes, ownership, age, sign-out) is `oauthGrant/returnRecord.ts`.

import {
  isRecord,
  returnRecordFor,
  type ReturnNotice,
  type ReturnRecord,
} from "../oauthGrant/returnRecord";

export const TWITCH_RETURN_KEY = "helio.twitch.return";

export interface TwitchFormValues {
  name: string;
  dataset: string;
}

export type SavedTwitchReturn = ReturnRecord<TwitchFormValues>;

function parseValues(value: unknown): TwitchFormValues | null {
  if (!isRecord(value)) return null;
  const { name, dataset } = value;
  if (typeof name !== "string" || typeof dataset !== "string") return null;
  return { name, dataset };
}

const record = returnRecordFor(TWITCH_RETURN_KEY, "twitchReturn", parseValues, {
  sourcePage: true,
});

export const saveTwitchValuesRecord = record.saveValues;
export const saveTwitchCreatedSourceRecord = record.saveCreatedSource;
export const saveTwitchSourcePageRecord = record.saveSourcePage;
export const takeTwitchReturnRecord = record.take;

const FAILURE_MESSAGES: Record<string, string> = {
  access_denied: "Twitch was not connected: access was declined.",
  invalid_state: "That connection attempt expired or was not recognised. Try connecting again.",
  exchange_failed: "Twitch would not complete the connection. Try connecting again.",
  scope_not_granted:
    "Helio needs permission to read your followers, and it was not granted. Try again and allow it.",
  storage_unavailable: "Helio cannot store the connection right now. Try again later.",
  unavailable: "Helio could not check your session just now. Try connecting again.",
  signed_out: "You were signed out before the connection finished. Sign in and connect again.",
};
const GENERIC_FAILURE = "Could not connect Twitch. Try again.";

/** The outcome message for a callback `twitch=<status>`. */
export function twitchReturnNotice(status: string, saved: SavedTwitchReturn | null): ReturnNotice {
  if (status === "connected") {
    const message =
      saved?.kind === "sourcePage"
        ? `Twitch connected. Preview ${saved.sourcePage.name} to check it.`
        : saved?.kind === "createdSource"
          ? `Twitch connected. Refresh ${saved.createdSource.name} to read it.`
          : saved?.kind === "values"
            ? "Twitch connected. Your form is back as you left it."
            : "Twitch connected. Open Add source to pick up where you left off.";
    return { tone: "success", message };
  }
  return { tone: "error", message: FAILURE_MESSAGES[status] ?? GENERIC_FAILURE };
}
