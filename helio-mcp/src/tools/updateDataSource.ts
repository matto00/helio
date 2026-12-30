/**
 * HEL-1907 — `update_data_source`: rename a data source and/or edit a REST, SQL, Cloud Storage, S3, BigQuery or Snowflake source's
 * config in place (`PATCH /api/data-sources/:id`). Split from `writeEdits.ts` so a unit test can import just this surface.
 *
 * `config` is a merge-patch: an omitted key keeps its stored value, `null` on an optional key resets it to its default. The keys and
 * bounds are exactly the ones create takes (`restDataSourceSchema.ts`), and the schema is `.strict()`: the connector, a bare `url`, an
 * auth secret, a bucket, a region, a project, an account, a role, a warehouse, a key and every SQL connection field but `tlsMode` are
 * fixed when the source is created, so naming one fails loudly here, before any request, instead of reaching a backend that would
 * answer 400 (or be handed a secret it must never receive). `database` is accepted for Snowflake; the backend refuses it on a SQL source.
 */

import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import {
  maxResponseBytesSchema,
  restPaginationSchema,
  restRateLimitSchema,
  rowCapSchema,
} from "./restDataSourceSchema.js";
import { guarded } from "./writeResult.js";
import { withTlsWarning } from "../tlsWarning.js";

const queryParamPair = z.object({ name: z.string(), value: z.string() }).strict();
const clearable = <T extends z.ZodType>(schema: T) => schema.nullable().optional();

export const updateDataSourceConfigSchema = z
  .object({
    // REST data-shaping: a change re-reads the source and re-detects its column types.
    endpoint: z.string().optional(),
    method: z.string().optional(),
    queryParams: clearable(z.union([z.array(queryParamPair), z.record(z.string(), z.string())])),
    headers: clearable(z.record(z.string(), z.string())),
    body: clearable(z.string()),
    bodyContentType: clearable(z.string()),
    rootSelector: clearable(z.string()),
    parameters: clearable(z.record(z.string(), z.string())),
    // Google Cloud Storage and Amazon S3: every change re-reads the source, `rowCap` below included. The bucket, region, endpoint and key are
    // not accepted: they decide where the stored key is used.
    objectKey: z.string().min(1).optional(),
    objectMatch: clearable(z.enum(["prefix", "glob"])),
    refreshMode: clearable(z.enum(["same", "newest"])),
    format: clearable(z.string()),
    // REST tuning, and SQL `rowCap`: never re-reads a REST or SQL source.
    pagination: clearable(restPaginationSchema),
    rateLimit: clearable(restRateLimitSchema),
    rowCap: clearable(rowCapSchema),
    maxResponseBytes: clearable(maxResponseBytesSchema),
    // SQL data-shaping; also BigQuery's and Snowflake's query.
    query: z.string().min(1).optional(),
    // BigQuery (a source that reads a table) and Snowflake (HEL-2321): no edit of either runs a billed query.
    table: z.string().min(1).optional(),
    database: clearable(z.string()),
    schema: clearable(z.string()),
    // SQL TLS (HEL-1864): the one editable SQL connection field; tuning-only (never reads the source); null resets to `verify`.
    tlsMode: clearable(z.enum(["verify", "insecure"])),
  })
  .strict()
  .refine((config) => Object.keys(config).length > 0, {
    message: "config must name at least one field",
  });

export type UpdateDataSourceConfig = z.infer<typeof updateDataSourceConfigSchema>;

export interface UpdateDataSourceBody {
  name?: string;
  config?: UpdateDataSourceConfig;
}

const CREATE_ONLY_NOTE =
  "the connector, the SQL connection fields (dialect, host, port, database, user, password; tlsMode is the one that can change), a Cloud Storage or S3 source's bucket, region, endpoint and key, a BigQuery source's project, location, dataset and key, and a Snowflake source's account, user, role, warehouse and key cannot be changed after the source is created";

function describe(error: z.ZodError): string {
  return error.issues
    .map((issue) => {
      if (issue.code === "unrecognized_keys")
        return `${issue.keys.join(", ")}: not editable (${CREATE_ONLY_NOTE})`;
      return issue.path.length > 0 ? `${issue.path.join(".")}: ${issue.message}` : issue.message;
    })
    .join("; ");
}

/** The PATCH body of `update_data_source`: only what the caller supplied, `config` validated. Throws, naming the field, when the call is
 *  empty or any value is out of bounds, so no request is ever sent for it. */
export function buildUpdateDataSourceBody(args: {
  name?: string;
  config?: unknown;
}): UpdateDataSourceBody {
  if (args.name === undefined && args.config === undefined) {
    throw new Error("update_data_source needs name or config (or both): there is nothing to patch");
  }
  const body: UpdateDataSourceBody = {};
  if (args.name !== undefined) {
    if (args.name.trim() === "") throw new Error("name must not be blank");
    body.name = args.name;
  }
  if (args.config !== undefined) {
    const parsed = updateDataSourceConfigSchema.safeParse(args.config);
    if (!parsed.success) throw new Error(`Invalid config: ${describe(parsed.error)}`);
    body.config = parsed.data;
  }
  return body;
}

export async function updateDataSourceHandler(
  api: HelioApi,
  args: { dataSourceId: string; name?: string; config?: unknown },
) {
  return guarded(async () =>
    withTlsWarning(await api.updateDataSource(args.dataSourceId, buildUpdateDataSourceBody(args))),
  );
}

export const UPDATE_DATA_SOURCE_DESCRIPTION =
  "Rename a data source and/or edit a REST, SQL, Cloud Storage, S3, BigQuery or Snowflake source's settings in place (PATCH /api/data-sources/:id), without the " +
  "delete-and-recreate round trip (a source a pipeline reads cannot be deleted). At least one of `name` or `config` is required.\n" +
  "`config` is a merge-patch: an omitted key keeps its stored value; `null` on an optional key resets it to its default. REST keys: " +
  "`endpoint`, `method`, `queryParams`, `headers`, `body`, `bodyContentType`, `rootSelector`, `parameters` (data-shaping), " +
  "`pagination`, `rateLimit`, `rowCap`, `maxResponseBytes` (tuning). SQL keys: `query` (data-shaping), `rowCap`, `tlsMode` " +
  '("verify", the default, or the owner-only opt-out "insecure"; tuning-only, null resets to verify; the result carries `tlsWarning` ' +
  "while the source is insecure). Cloud Storage and S3 keys: `objectKey` (path, prefix or pattern), `objectMatch` " +
  '("prefix", "glob"; null = one file), `refreshMode` ("same", "newest"), `format`, `rowCap`. Every change re-reads; their ' +
  "bucket, region, endpoint and key are fixed (create a new source). BigQuery keys: `rowCap`, and `query` or `table` (whichever the " +
  "source reads). Snowflake keys: `rowCap`, `query`, `database`, `schema`. Their project, location, dataset, account, user, role, " +
  "warehouse and key are fixed. An edit of a BigQuery source runs no billed query: its columns come from a free dry run or the " +
  "table's description. A Snowflake source keeps its old columns after an edit until it is refreshed, which can start the warehouse " +
  'and which this server has no tool for: the user can do it in the app, with "Re-read columns" in the source\'s settings. ' +
  "Bounds are the " +
  "create tools' (`rowCap` 1..25000, `maxResponseBytes` 1..16777216, `pagination` and `rateLimit` as in create_rest_data_source); an " +
  "out-of-range value is refused before any request, never clamped. The connector (`connectorId`), a bare `url`, auth secrets and the " +
  "SQL connection fields (dialect, host, port, database, user, password) cannot be changed after create and are refused by name; " +
  "`tlsMode` is the one SQL connection setting that can. This tool can turn verification on but NOT off: on a source that keeps " +
  'a password, changing "verify" to "insecure" is refused (403) and must be done by the user in the app, in the source\'s ' +
  "settings; so after turning it on here you cannot undo it.\n" +
  "A data-shaping change of a REST, SQL, Cloud Storage or S3 source re-reads it and RE-DETECTS every column type (a type picked at create is not kept); a pipeline that " +
  "reads the source uses the new config on its next run (nothing auto-runs; `analyze` reports schema drift). A tuning-only edit of a " +
  "REST or SQL source never reads it. A `pagination` or `rowCap` change clears the source's stored paging warning.\n" +
  "Returns the updated data source for a name-only call; with `config`, the create envelope `{source, inferredSchema, rowCapNotice, " +
  "pagingNotice, fetchError}` (`inferredSchema` only when the source was re-read; `fetchError` when that read failed, in which case " +
  "the edit is still saved and the previous schema kept).";
