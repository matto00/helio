/**
 * The size-bounded list/row read tools (HEL-1765): `list_data_sources`, `list_pipelines` and `get_dataset_rows`.
 *
 * Split from `read.ts`. Each returns text at most `READ_RESPONSE_CAP_CHARS` long, shortened by whole entities, with a
 * `page` marker (why it stopped, the counts, the exact next arguments) in the response itself.
 */

import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import { READ_RESPONSE_CAP_CHARS, fitToCap, renderListPage, stoppedBy } from "../responseCap.js";
import { tlsWarningOf } from "../tlsWarning.js";
import { INFERRED_SCHEMA_TYPES_NOTE } from "./canonicalColumnTypes.js";
import { guardedText } from "./toolResult.js";

/** Default page sizes, calibrated so a default page of realistic entities is at most ~80% of the cap. */
export const DEFAULT_SOURCES_LIMIT = 7;
export const DEFAULT_PIPELINES_LIMIT = 12;
export const DEFAULT_ROWS_LIMIT = 50;

const CAP_TEXT = READ_RESPONSE_CAP_CHARS.toLocaleString("en-US");

export function registerListDataSources(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "list_data_sources",
    {
      title: "List data sources",
      description:
        "List data sources (CSV, REST API, SQL, static) — the roots of the canonical path " +
        "DataSource → Pipeline → DataType → Panel. Discriminated on `type`. Each entry's `tag` " +
        "(HEL-366, omitted when unset) is its free-form grouping key. Optional `tag` param " +
        "restricts to the caller's sources with an exact tag match — a preview of exactly what " +
        "teardown_resources would discover for that tag, without deleting anything. A REST source " +
        "carries `pagingWarning` ({reason, message, observedAt}) only while its last paged read stopped " +
        "early (page_size_clamped or next_path_missing): its rows are then incomplete, and `message` " +
        'says what to change. A SQL source created or switched to `tlsMode: "insecure"` (HEL-1864; every source that predates ' +
        "it was grandfathered as insecure) carries `tlsWarning`: its password and data can be read or changed in transit. " +
        "PAGED and CAPPED: the default page is " +
        `${DEFAULT_SOURCES_LIMIT} sources (\`limit\`, max 500, with \`offset\`), and a response is never longer than ` +
        `${CAP_TEXT} characters (shortened to whole entries; the one exception, flagged \`oversizedEntity: true\`, is a single entry that alone is larger); a larger \`limit\` with \`lean\` returns more per call. The response is {items, total, offset, limit, page}; ` +
        "`page` says how many were returned of `total`, why it stopped (`stoppedBy`: end, limit or cap) and, when more remain, " +
        "`page.next` holds the exact arguments (`offset`) of the next call: repeat until it is absent to read every source. " +
        "`lean: true` returns only {id, name, type, tag} per entry (no schema, no `pagingWarning`, no `tlsWarning`): use it to find a source " +
        "cheaply, then read the one you need." +
        INFERRED_SCHEMA_TYPES_NOTE,
      inputSchema: {
        limit: z.number().int().positive().max(500).optional(),
        offset: z.number().int().nonnegative().optional(),
        tag: z.string().min(1).optional(),
        lean: z.boolean().optional(),
      },
    },
    ({ limit, offset, tag, lean }) =>
      guardedText(async () => {
        const effectiveLimit = limit ?? DEFAULT_SOURCES_LIMIT;
        const start = offset ?? 0;
        const page = await api.listDataSources(effectiveLimit, start, tag);
        const items: unknown[] = lean
          ? page.items.map((s) => ({
              id: s.id,
              name: s.name,
              type: s.type,
              ...(s.tag ? { tag: s.tag } : {}),
            }))
          : page.items.map((s) => ({ ...s, ...tlsWarningOf(s) }));
        return renderListPage(items, page.total, start, effectiveLimit);
      }),
  );
}

export function registerListPipelines(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "list_pipelines",
    {
      title: "List pipelines",
      description:
        "List pipelines as summaries (source, last-run status/row-count). Pipelines are the only " +
        "path that produces panel-bindable Outputs (see get_workspace_context / list_outputs). " +
        "Use get_pipeline or " +
        "analyze_pipeline for step detail. Each entry's `tag` (HEL-366, omitted when unset) is its " +
        "free-form grouping key. Optional `tag` param restricts to the caller's pipelines with an " +
        "exact tag match — a preview of exactly what teardown_resources would discover for that " +
        "tag, without deleting anything. PAGED and CAPPED: the response is an envelope {items, total, offset, limit, page} " +
        `(not a bare array); the default page is ${DEFAULT_PIPELINES_LIMIT} pipelines (\`limit\`, max 500, with \`offset\`), ` +
        `and a response is never longer than ${CAP_TEXT} characters (shortened to whole entries; the one exception, flagged \`oversizedEntity: true\`, is a single entry that alone is larger); a larger \`limit\` with \`lean\` returns more per call. \`page\` says how many ` +
        "were returned of `total`, why it stopped (`stoppedBy`: end, limit or cap) and, when more remain, `page.next` " +
        "holds the exact `offset` of the next call: repeat until it is absent to read every pipeline. `lean: true` returns " +
        "only {id, name, tag, lastRunStatus} per entry: use it to find a pipeline cheaply.",
      inputSchema: {
        limit: z.number().int().positive().max(500).optional(),
        offset: z.number().int().nonnegative().optional(),
        tag: z.string().min(1).optional(),
        lean: z.boolean().optional(),
      },
    },
    ({ limit, offset, tag, lean }) =>
      guardedText(async () => {
        const effectiveLimit = limit ?? DEFAULT_PIPELINES_LIMIT;
        const start = offset ?? 0;
        const all = await api.listPipelines(tag);
        const slice = all.slice(start, start + effectiveLimit);
        const items: unknown[] = lean
          ? slice.map((p) => ({
              id: p.id,
              name: p.name,
              ...(p.tag ? { tag: p.tag } : {}),
              lastRunStatus: p.lastRunStatus,
            }))
          : slice;
        return renderListPage(items, all.length, start, effectiveLimit);
      }),
  );
}

export function registerGetDatasetRows(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "get_dataset_rows",
    {
      title: "Get dataset rows (paged)",
      description:
        "Read rows of a `dataset` source (GET /api/data-sources/:id/rows), ordered by ascending " +
        "`seq`. Each row carries id/seq/updatedAt plus its full POSITIONAL `data` array (column " +
        "order matches get_dataset_schema, never a keyed object). `cursor` is a NUMBER (the " +
        "previous page's `nextCursor`, itself a row seq — not an opaque string token); omit it for " +
        "the first page. `nextCursor` is genuinely ABSENT from the response on the last page, " +
        "never `null` — its presence is exactly how to tell whether more pages remain. `total` is " +
        "the source's full row count as of this request. CAPPED: the default `limit` is " +
        `${DEFAULT_ROWS_LIMIT} rows (max 500) and a response is never longer than ${CAP_TEXT} characters (the one exception, flagged \`oversizedEntity: true\`, is a single row that alone is larger): a page the cap ` +
        "shortens to whole rows returns a `nextCursor` that resumes exactly after its last row. `page` says how many rows " +
        "came back, why it stopped (`stoppedBy`: end, limit or cap) and `page.next` holds the next call's `cursor`.",
      inputSchema: {
        dataSourceId: z.string().min(1),
        cursor: z.number().int().nonnegative().optional(),
        limit: z.number().int().positive().max(500).optional(),
      },
    },
    ({ dataSourceId, cursor, limit }) =>
      guardedText(async () => {
        const effectiveLimit = limit ?? DEFAULT_ROWS_LIMIT;
        const res = await api.getDatasetRows(dataSourceId, cursor, effectiveLimit);
        const build = (kept: typeof res.rows, oversized: boolean): string => {
          const cut = kept.length < res.rows.length;
          const nextCursor = cut ? kept[kept.length - 1]?.seq : res.nextCursor;
          const more = cut || nextCursor !== undefined;
          const by = stoppedBy(more, cut);
          const reason = by === "cap" ? `the ${CAP_TEXT}-character response cap` : "the page size";
          return JSON.stringify(
            {
              rows: kept,
              ...(nextCursor !== undefined ? { nextCursor } : {}),
              total: res.total,
              limit: effectiveLimit,
              page: {
                returned: kept.length,
                total: res.total,
                ...(cursor !== undefined ? { cursor } : {}),
                stoppedBy: by,
                ...(nextCursor !== undefined
                  ? {
                      next: { cursor: nextCursor },
                      note: `${kept.length} rows returned of ${res.total} (stopped by ${reason}); call again with cursor: ${nextCursor}.`,
                    }
                  : {}),
              },
              ...(oversized ? { oversizedEntity: true } : {}),
            },
            null,
            2,
          );
        };
        const { count, oversized } = fitToCap(
          res.rows,
          (kept) => build(kept, false),
          READ_RESPONSE_CAP_CHARS,
        );
        return build(res.rows.slice(0, count), oversized);
      }),
  );
}
