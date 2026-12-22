// HEL-514 D5: the backend accepts a spreadsheet id matching ^[A-Za-z0-9_-]+$ (GoogleSheetsSourceConfig); the form also takes the URL
// people copy from the address bar and pulls the id out of `/spreadsheets/d/<id>`.

const ID = /^[A-Za-z0-9_-]+$/;
const SHEETS_PATH = /\/spreadsheets\/(?:u\/\d+\/)?d\/([A-Za-z0-9_-]+)(?:\/|$)/;

/** The spreadsheet id in `input` (a bare id or a docs.google.com Sheets URL), or null when it is neither. */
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
