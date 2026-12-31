// HEL-2258: the rows a panel holds, read again as one window. A joint read carries at most 200 rows per read, so a longer
// window is several reads, asked for in one turn so that they travel in one request. All of them must answer for the
// same saved table (`version` and `total`); otherwise the window is read again, and after that the caller keeps what it
// shows.

import type { FilteredMetric } from "../../pipelines/services/outputService";
import { mergeColumns } from "./columnOrder";

/** The most rows one read of a refresh asks for (the joint read's own limit). */
export const ROWS_PAGE = 200;
/** The most loaded rows a refresh reads again: the most a live pipeline may save. Above it the first page is read. */
export const MAX_KEPT_ROWS = 1_000;
const TRIES = 3;

/** What one rows read answers, from either rows route. */
export interface RowsChunk {
  items: Record<string, unknown>[];
  total: number;
  materialized: boolean;
  metric?: FilteredMetric | null;
  columns?: string[];
  /** Names the saved table the rows came from; absent from an older server. */
  version?: string;
}

export type ReadRows = (offset: number, limit: number) => Promise<RowsChunk>;

/** The rows `0..count`, all from one saved table, or `null` if the table kept changing between the reads. */
export async function readRowsFromStart(
  read: ReadRows,
  count: number,
  schemaNames: string[] | undefined,
): Promise<RowsChunk | null> {
  const offsets: number[] = [];
  for (let offset = 0; offset < count; offset += ROWS_PAGE) offsets.push(offset);
  for (let attempt = 0; attempt < TRIES; attempt++) {
    const chunks = await Promise.all(
      offsets.map((offset) => read(offset, Math.min(ROWS_PAGE, count - offset))),
    );
    const [first, ...rest] = chunks;
    if (rest.every((c) => c.version === first.version && c.total === first.total)) {
      return {
        ...first,
        items: chunks.flatMap((c) => c.items),
        columns: rest.reduce(
          (columns, c) => mergeColumns(columns, c.columns, schemaNames),
          first.columns,
        ),
      };
    }
  }
  return null;
}
