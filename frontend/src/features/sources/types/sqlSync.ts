// HEL-2279: an incremental SQL source's wire types and the words shown about it. The texts are listed
// in the change's `texts.md`.

export type SqlSyncMode = "replace" | "incremental";

/** `GET /api/sources/:id/sync-state` (schemas/sources/sql-sync-state-response.schema.json). */
export interface SqlSyncState {
  syncMode: SqlSyncMode;
  cursorColumn?: string;
  storedRows: number;
  droppedRows: number;
  lastDroppedAt?: string;
  lastValue?: string;
  lastSyncedAt?: string;
  moreRowsWaiting: boolean;
  olderRowsUnread: boolean;
}

export const SQL_SYNC_TEXT = {
  modeLabel: "Rows to read",
  allRows: "All rows",
  newRows: "Only new rows",
  allRowsHint: "Each run reads the whole query again.",
  newRowsHint: "Each run reads the rows added since the last one and keeps them in Helio.",
  columnLabel: "Column that shows which rows are new",
  columnsUnknown: "Infer the schema first",
  // The edit form has no infer button; its page offers "Refresh source" exactly while no column is known.
  columnsUnknownSaved: "Refresh the source first",
  rowCapHint:
    "Most rows one run reads from your database, at most 10,000. Leave empty for the default.",
  columnsAddedConfirm: "Changing this re-reads the source and adds new columns to its list.",
  columnHint:
    "Choose a date, a time stamp or a number that grows with every new row. It must never be empty.",
  columnMissing: "Choose the column that shows which rows are new",
  limitsNote:
    "Keeps the newest rows, up to 10,000; fewer when the rows are large. The first run reads the newest rows, up to the row cap. Older rows are never read.",
  lateRowsNote:
    "A row saved later with an older value is not read, and a row deleted in your database stays here. A row that changes is not updated here: if its column value grows too, it is added again as a new row.",
  mysqlNote: "Runs read the query in UTC, so their time stamps are shown in UTC.",
  keepRows: "Keep them and go on from the last value",
  removeRows: "Remove them and start over",
  removeAndSave: "Remove and save",
  storedTitle: "Stored rows",
  nothingStored: "Nothing is stored yet. The next run reads the newest rows.",
  moreWaiting: "More new rows are waiting. The next run reads them.",
  olderUnread: "Older rows were not read.",
  startOver: "Start over",
  startOverFailed: "Failed to start over.",
  readFailed: "Failed to read the stored rows.",
} as const;

const storedRows = (rows: number): string =>
  `${rows.toLocaleString()} stored ${rows === 1 ? "row" : "rows"}`;

const areRemoved = (rows: number): string =>
  `The ${storedRows(rows)} ${rows === 1 ? "is" : "are"} removed`;

export const storedRowsQuestion = (rows: number): string =>
  `What should happen to the ${storedRows(rows)}?`;

export const otherColumnConfirm = (rows: number): string =>
  `Track another column? ${areRemoved(rows)}, and the next run starts over with the newest rows.`;

export const allRowsConfirm = (rows: number): string =>
  `Read all rows again? ${areRemoved(rows)}. Rows that no longer exist in your database can't be brought back.`;

export const startOverConfirm = (rows: number): string =>
  `Start over? ${areRemoved(rows)}, and the next run reads the newest rows again. Rows that no longer exist in your database can't be brought back.`;
