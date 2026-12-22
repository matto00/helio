// The spreadsheet id of a bare id or a docs.google.com Sheets URL (`/spreadsheets/d/<id>`). The backend accepts ^[A-Za-z0-9_-]+$ for the id
// (GoogleSheetsSourceConfig). Kept in step with the web form's `parseSpreadsheetId` (frontend/src/features/sources/googleSheets): the two
// packages share no code, so the pair is covered by the same cases in both test files.

const ID = /^[A-Za-z0-9_-]+$/;
const SHEETS_PATH = /\/spreadsheets\/(?:u\/\d+\/)?d\/([A-Za-z0-9_-]+)(?:\/|$)/;

/** The spreadsheet id in `input`, or null when it is neither an id nor a Sheets link. */
export function parseSpreadsheetId(input: string): string | null {
  const text = input.trim();
  if (text === "") return null;
  if (ID.test(text)) return text;
  let url: URL;
  try {
    url = new URL(text);
  } catch {
    return null;
  }
  if (url.protocol !== "https:" && url.protocol !== "http:") return null;
  if (url.hostname !== "docs.google.com") return null;
  return SHEETS_PATH.exec(url.pathname)?.[1] ?? null;
}
