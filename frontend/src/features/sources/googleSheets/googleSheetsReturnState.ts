// HEL-514 D6: what the Add source flow keeps across the round trip to Google, and what the user is told when they come back.
//
// One record under one sessionStorage key, in one of two shapes (design D6), each naming its user (`userId`: the record is shown to that
// user only, deleted by a sign-out, and deleted unread for anyone else):
//   - before a create:  { userId, returnPath, brandId, values, savedAt }  -> the form is reopened with those values
//   - after a create whose read failed: { userId, returnPath, createdSource: {id, name}, savedAt }, NO values
//                                                                       -> nothing reopens (Create is never offered twice)
// `returnPath` is the pathname + search the user left from. sessionStorage is per tab, so a consent finished in another tab finds
// nothing: that is the "nothing saved" case. The record carries no token and no credential, only what the user typed.

import { registerSessionReset } from "../../../shared/session/sessionReset";

export const RETURN_KEY = "helio.googleSheets.return";
export const RETURN_MAX_AGE_MS = 15 * 60 * 1000;

export interface SheetsFormValues {
  name: string;
  connectorId: string | null;
  spreadsheet: string;
  tab: string;
  range: string;
}

export type SavedReturn =
  | {
      kind: "values";
      returnPath: string;
      brandId: string;
      values: SheetsFormValues;
      /** Saved from an Add source step nested in another modal (create pipeline, add root): the return cannot restore that modal. */
      nested: boolean;
      savedAt: number;
    }
  | {
      kind: "createdSource";
      returnPath: string;
      createdSource: { id: string; name: string };
      savedAt: number;
    };

export interface ReturnNotice {
  tone: "success" | "error";
  message: string;
}

/** A brand id as the registry spells it (`google_sheets`, `rest_api`): lower-case letters, digits and underscores. The record keeps nothing
 *  else from a brand, and an id of any other shape is neither saved nor read back. */
const BRAND_ID = /^[a-z][a-z0-9_]{0,63}$/;

function write(record: object): void {
  try {
    window.sessionStorage.setItem(RETURN_KEY, JSON.stringify(record));
  } catch {
    // Storage unavailable (private mode, quota): the round trip then lands with nothing saved, which is handled.
  }
}

export function saveValuesRecord(
  userId: string,
  returnPath: string,
  brandId: string,
  values: SheetsFormValues,
  now: number = Date.now(),
  nested = false,
): void {
  if (!BRAND_ID.test(brandId)) return;
  write({ userId, returnPath, brandId, values, savedAt: now, ...(nested ? { nested: true } : {}) });
}

export function saveCreatedSourceRecord(
  userId: string,
  returnPath: string,
  createdSource: { id: string; name: string },
  now: number = Date.now(),
): void {
  write({ userId, returnPath, createdSource, savedAt: now });
}

function removeRecord(): void {
  try {
    window.sessionStorage.removeItem(RETURN_KEY);
  } catch {
    // Storage unavailable: nothing was saved either.
  }
}

// Sign-out (logout, a 401, a session check answered 401) discards the record: it holds what a user typed. This module is imported by
// `store/store.ts`, so the hook is registered on every page load, including the full load back from Google.
registerSessionReset("googleSheetsReturn", { covers: [], reset: removeRecord });

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** Only a path inside the app: one `/`, never `//host` or an absolute URL. */
function isLocalPath(value: unknown): value is string {
  return typeof value === "string" && value.startsWith("/") && !value.startsWith("//");
}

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

function parse(raw: string, userId: string): SavedReturn | null {
  let json: unknown;
  try {
    json = JSON.parse(raw);
  } catch {
    return null;
  }
  if (!isRecord(json) || !isLocalPath(json.returnPath) || typeof json.savedAt !== "number") {
    return null;
  }
  // Whose it is: a record of another user, or one with no user id, is never shown.
  if (json.userId !== userId) return null;
  const { returnPath, savedAt } = json;
  if (isRecord(json.createdSource)) {
    const { id, name } = json.createdSource;
    if (typeof id !== "string" || typeof name !== "string") return null;
    return { kind: "createdSource", returnPath, createdSource: { id, name }, savedAt };
  }
  const values = parseValues(json.values);
  if (!values || typeof json.brandId !== "string" || !BRAND_ID.test(json.brandId)) return null;
  return {
    kind: "values",
    returnPath,
    brandId: json.brandId,
    values,
    nested: json.nested === true,
    savedAt,
  };
}

/** Reads the signed-in user's record and deletes it (a landing is consumed once). A malformed, foreign-path, another user's, user-less or
 *  older-than-15-minutes record reads as nothing saved, and is deleted too. While `userId` is null (the user is not known yet) nothing is
 *  read or deleted, so a landing during auth loading loses nothing. */
export function takeReturnRecord(
  userId: string | null,
  now: number = Date.now(),
): SavedReturn | null {
  if (userId === null) return null;
  let raw: string | null = null;
  try {
    raw = window.sessionStorage.getItem(RETURN_KEY);
    window.sessionStorage.removeItem(RETURN_KEY);
  } catch {
    return null;
  }
  if (raw === null) return null;
  const record = parse(raw, userId);
  if (!record || now - record.savedAt > RETURN_MAX_AGE_MS) return null;
  return record;
}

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
export function returnNotice(status: string, record: SavedReturn | null): ReturnNotice {
  if (status === "connected") {
    const message =
      record?.kind === "createdSource"
        ? `Google Sheets connected. Refresh ${record.createdSource.name} to read it.`
        : record?.kind === "values"
          ? "Google Sheets connected. Your form is back as you left it."
          : "Google Sheets connected. Open Add source to pick up where you left off.";
    return { tone: "success", message };
  }
  return { tone: "error", message: FAILURE_MESSAGES[status] ?? GENERIC_FAILURE };
}
