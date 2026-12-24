/**
 * `create_bigquery_data_source` (HEL-527): a Google BigQuery source read with a service-account key. The key is a
 * credential, so it rides in this call's input only, is stored encrypted by the backend, and is never part of any
 * result (the backend returns the key's `clientEmail` and `hasServiceAccountKey` instead).
 */

import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import { rowCapSchema } from "./restDataSourceSchema.js";
import { guarded } from "./writeResult.js";

export const createBigQueryDataSourceSchema = z
  .object({
    name: z.string().min(1),
    projectId: z.string().min(1),
    serviceAccountKey: z.string().min(1),
    dataset: z.string().min(1).optional(),
    table: z.string().min(1).optional(),
    query: z.string().min(1).optional(),
    location: z.string().min(1).optional(),
    rowCap: rowCapSchema.optional(),
  })
  .refine((v) => (v.query !== undefined) !== (v.dataset !== undefined || v.table !== undefined), {
    message: "Give either `query`, or `dataset` and `table`, never both and never neither.",
  })
  .refine((v) => v.query !== undefined || (v.dataset !== undefined && v.table !== undefined), {
    message: "Table mode needs both `dataset` and `table`.",
  });

export function registerBigQuerySourceTools(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "create_bigquery_data_source",
    {
      title: "Create data source (BigQuery)",
      description:
        "Create a `bigquery` data source read with a Google service-account key. Give either `query` (a single read-only " +
        "SELECT) or `dataset` and `table` (a base table; a view or external table is refused with a pointer to query mode). " +
        "`serviceAccountKey` is the key file's JSON text; it is stored encrypted and is never returned (the result carries " +
        "`clientEmail` and `hasServiceAccountKey` instead). Reads are read-only (scope cloud-platform.read-only), a query " +
        "that is not a SELECT is refused, and a query whose dry run estimates more than 1 GiB billed is refused " +
        "(the cap is fixed). The backend reads once at creation: on success the response includes the typed " +
        "`inferredSchema`; on failure it returns `inferredSchema: null` and a fetchError message. Build a pipeline over " +
        "the returned source id (create_pipeline, with an `outputs[]` entry) to produce a panel-bindable Output. " +
        "BigQuery sources may be turned off for this account: the backend then refuses with 403 `FEATURE_OFF` and this " +
        "tool reports that refusal as an error; tell the user, do not retry.",
      inputSchema: {
        name: z.string().min(1),
        projectId: z.string().min(1),
        serviceAccountKey: z.string().min(1),
        dataset: z.string().min(1).optional(),
        table: z.string().min(1).optional(),
        query: z.string().min(1).optional(),
        location: z.string().min(1).optional(),
        rowCap: rowCapSchema.optional(),
      },
    },
    (input) =>
      guarded(async () => {
        const parsed = createBigQueryDataSourceSchema.safeParse(input);
        // The message names the rule only, never the input (the input holds the key).
        if (!parsed.success) throw new Error(parsed.error.issues.map((i) => i.message).join("; "));
        return api.createBigQueryDataSource(parsed.data);
      }),
  );
}
