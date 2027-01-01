// HEL-1907: the client of `PATCH /api/data-sources/:id` with `config`. A NEW file: `dataSourceService.ts` is over its size budget.

import { httpClient } from "../../../services/httpClient";
import type { EditSourceResult, SourceConfigPatch } from "../types/sourceConfigEdit";
import { withSourceColumns } from "./createEnvelope";

/** Sends exactly the keys in `config` (the caller builds it from the controls the user touched). An empty patch is a caller bug, and the
 *  server refuses it, so it is refused here before any request. */
export async function patchSourceConfig(
  sourceId: string,
  config: SourceConfigPatch,
  /** HEL-2279: SQL only, with a change of query, column or mode: the stored rows are removed. */
  clearStoredRows = false,
): Promise<EditSourceResult> {
  if (Object.keys(config).length === 0) throw new Error("Nothing to save: no setting was changed.");
  const response = await httpClient.patch<EditSourceResult>(`/api/data-sources/${sourceId}`, {
    config,
    ...(clearStoredRows ? { clearStoredRows } : {}),
  });
  return withSourceColumns(response.data);
}
