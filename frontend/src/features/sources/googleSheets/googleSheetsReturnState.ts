// HEL-514 D6: what the Add source flow keeps across the round trip to Google, and what the user is told when they come back. The record
// itself (shapes, ownership, age, sign-out) is `oauthGrant/returnRecord.ts`.

import {
  isRecord,
  returnRecordFor,
  type ReturnNotice,
  type ReturnRecord,
} from "../oauthGrant/returnRecord";

export { RETURN_MAX_AGE_MS } from "../oauthGrant/returnRecord";
export type { ReturnNotice };

export const RETURN_KEY = "helio.googleSheets.return";

export interface SheetsFormValues {
  name: string;
  connectorId: string | null;
  spreadsheet: string;
  tab: string;
  range: string;
}

export type SavedReturn = ReturnRecord<SheetsFormValues>;

function parseValues(value: unknown): SheetsFormValues | null {
  if (!isRecord(value)) return null;
  const { name, connectorId, spreadsheet, tab, range } = value;
  if (
    typeof name !== "string" ||
    typeof spreadsheet !== "string" ||
    typeof tab !== "string" ||
    typeof range !== "string" ||
    !(connectorId === null || typeof connectorId === "string")
  ) {
    return null;
  }
  return { name, connectorId, spreadsheet, tab, range };
}

const record = returnRecordFor(RETURN_KEY, "googleSheetsReturn", parseValues, {
  sourcePage: true,
});

export const saveValuesRecord = record.saveValues;
export const saveCreatedSourceRecord = record.saveCreatedSource;
export const saveSheetsSourcePageRecord = record.saveSourcePage;
export const takeReturnRecord = record.take;

const FAILURE_MESSAGES: Record<string, string> = {
  access_denied: "Google Sheets was not connected: access was declined.",
  invalid_state: "That connection attempt expired or was not recognised. Try connecting again.",
  exchange_failed: "Google would not complete the connection. Try connecting again.",
  scope_not_granted:
    "Google Sheets needs read-only access to your spreadsheets, and it was not granted. Try again and allow it.",
  no_refresh_token: "Google did not give Helio a lasting connection. Try connecting again.",
  storage_unavailable: "Helio cannot store the connection right now. Try again later.",
  unavailable: "Helio could not check your session just now. Try connecting again.",
  signed_out: "You were signed out before the connection finished. Sign in and connect again.",
};
const GENERIC_FAILURE = "Could not connect Google Sheets. Try again.";

/** The outcome message for a callback `googleSheets=<status>`. A failed status shows its own message whatever was saved, so a
 *  created-source record never turns a failure into "connected". */
export function returnNotice(status: string, saved: SavedReturn | null): ReturnNotice {
  if (status === "connected") {
    const message =
      saved?.kind === "sourcePage"
        ? `Google Sheets connected. Preview ${saved.sourcePage.name} to check it.`
        : saved?.kind === "createdSource"
          ? `Google Sheets connected. Refresh ${saved.createdSource.name} to read it.`
          : saved?.kind === "values"
            ? "Google Sheets connected. Your form is back as you left it."
            : "Google Sheets connected. Open Add source to pick up where you left off.";
    return { tone: "success", message };
  }
  return { tone: "error", message: FAILURE_MESSAGES[status] ?? GENERIC_FAILURE };
}
