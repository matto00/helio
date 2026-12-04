import type { DatasetSchemaResponse, RowResponseRow } from "../types/dataSource";

export const sourceId = "src-1";
export const schema: DatasetSchemaResponse = {
  fields: [{ name: "name", type: "string", required: false }],
};

export function page(rows: RowResponseRow[], nextCursor?: number) {
  return { rows, total: rows.length, nextCursor };
}
