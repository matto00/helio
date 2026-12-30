// HEL-2321: the BigQuery and Snowflake half of the edit-settings form's pure core. Both kinds are billed per read, so an edit never reads
// them: only the query (or table), Snowflake's database and schema, and the row cap are editable. The project, account, user, role,
// warehouse and key decide who pays and where the stored key is used.

import { refreshSource } from "../services/dataSourceService";
import type { BigQuerySource, DataSource, SnowflakeSource } from "../types/dataSource";
import type { SourceConfigPatch } from "../types/sourceConfigEdit";

export type WarehouseSource = BigQuerySource | SnowflakeSource;

export interface WarehouseEditState {
  table: string;
  database: string;
  schema: string;
}

export const EMPTY_WAREHOUSE_STATE: WarehouseEditState = { table: "", database: "", schema: "" };

export function isWarehouseSourceType(type: string): boolean {
  return type === "bigquery" || type === "snowflake";
}

export function isWarehouseSource(source: DataSource): source is WarehouseSource {
  return isWarehouseSourceType(source.type);
}

/** A BigQuery source reads either a query or a table, chosen at create; a Snowflake source always reads a query. */
export function readsTable(source: WarehouseSource): boolean {
  return source.type === "bigquery" && source.config.table !== undefined;
}

export function initWarehouseState(
  source: WarehouseSource,
): WarehouseEditState & { query: string } {
  if (source.type === "snowflake") {
    const c = source.config;
    return { table: "", database: c.database ?? "", schema: c.schema ?? "", query: c.query };
  }
  const c = source.config;
  return { ...EMPTY_WAREHOUSE_STATE, table: c.table ?? "", query: c.query ?? "" };
}

/** The patch keys of the touched controls (the row cap is the caller's). */
export function buildWarehousePatch(
  state: WarehouseEditState & { query: string },
  touched: ReadonlySet<string>,
): { patch: SourceConfigPatch; errors: Record<string, string> } {
  const patch: SourceConfigPatch = {};
  const errors: Record<string, string> = {};
  if (touched.has("query")) {
    if (state.query.trim() === "") errors.query = "Query is required.";
    else patch.query = state.query.trim();
  }
  if (touched.has("table")) {
    if (state.table.trim() === "") errors.table = "Table is required.";
    else patch.table = state.table.trim();
  }
  for (const key of ["database", "schema"] as const) {
    if (touched.has(key)) patch[key] = state[key].trim() || null;
  }
  return { patch, errors };
}

const WAREHOUSE_START =
  "can start your Snowflake warehouse, which uses your credits, at least one minute each time it starts.";

/** What saving anything but the row cap does about the source's columns: the sentence the confirmation shows, and whether the app has to
 *  ask for the columns after the save (the server describes a BigQuery source itself, for free; a Snowflake edit reads nothing). */
export const COLUMN_READ: Record<WarehouseSource["type"], { confirm: string; inApp: boolean }> = {
  bigquery: {
    confirm: "Changing this finds the source's columns again. BigQuery does not charge for that.",
    inApp: false,
  },
  snowflake: {
    confirm: `Changing this re-reads the source and re-detects its column types. This ${WAREHOUSE_START}`,
    inApp: true,
  },
};

/** What "Re-read columns" costs, shown before it reads: it refreshes the source with its saved settings. */
export function rereadCost(source: WarehouseSource): string {
  if (source.type === "snowflake") return `This reads the source again. It ${WAREHOUSE_START}`;
  return readsTable(source)
    ? "This reads the table's description and first rows. It runs no query."
    : "This runs the source's query, and Google bills you for it, at most 1 GiB.";
}

/** The read of a saved source's columns that its edit left to the app, or `null` when the server has already found them. Call it only
 *  after the user confirmed the save. */
export async function rereadAfterSave(source: WarehouseSource): Promise<DataSource | null> {
  return COLUMN_READ[source.type].inApp ? refreshSource(source.id, source.type) : null;
}
