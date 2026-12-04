import type { DatasetSchemaResponse, RowListResponse, RowResponseRow } from "../types/dataSource";

export const sourceId = "src-1";
export const schema: DatasetSchemaResponse = {
  fields: [{ name: "name", type: "string", required: false }],
};
export const onePage = (rows: RowResponseRow[]): RowListResponse => ({ rows, total: rows.length });
