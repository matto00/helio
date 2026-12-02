/**
 * `create_sql_data_source` and `add_pipeline_step`.
 *
 * A contiguous run of `registerWriteTools`' registrations, split from `write.ts` (HEL-1945) with
 * bodies and order unchanged; `write.ts` calls this at the run's original position.
 */

import { COMPUTE_EXPRESSION_DOC } from "./computeExpression.js";
import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import { addPipelineStepHandler } from "./assertSchemas.js";
import { guarded } from "./writeResult.js";

export function registerWritePipelineStepTools(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "create_sql_data_source",
    {
      title: "Create data source (SQL)",
      description:
        "Create a `sql` data source. `query` MUST be a single read-only SELECT — the backend rejects " +
        "DDL/DML keywords (CREATE, DROP, ALTER, DELETE, INSERT, UPDATE, TRUNCATE) anywhere in the text, " +
        "more than one statement (`;`-separated), write or session statements (MERGE, COPY, GRANT, SET, " +
        "...), any INTO clause (`SELECT ... INTO`, `INTO OUTFILE`) and, for a mysql dialect, MySQL " +
        "executable comments (`/*!`, `/*M!`), verbatim, and no " +
        "source is created if rejected. The backend runs the query once at creation time: on success " +
        "the response includes the re-inferred `inferredSchema`; on failure it returns " +
        "`inferredSchema: null` and a fetchError message. The password is redacted server-side and " +
        "never appears in this tool's result. Build a pipeline over the returned source id " +
        "(create_pipeline, with an `outputs[]` entry) to produce a panel-bindable Output.",
      inputSchema: {
        name: z.string().min(1),
        dialect: z.string().min(1),
        host: z.string().min(1),
        port: z.number().int(),
        database: z.string().min(1),
        user: z.string().min(1),
        password: z.string(),
        query: z.string().min(1),
      },
    },
    ({ name, dialect, host, port, database, user, password, query }) =>
      guarded(() =>
        api.createSqlDataSource({ name, dialect, host, port, database, user, password, query }),
      ),
  );

  // HEL-907 task 3.2: create_pipeline REMOVED from here (no alias) -- rewritten onto the
  // Outputs model in its own file, tools/pipelines.ts (registerPipelineTools), since its shape
  // changed materially (sourceId OR inline source, steps[] with parentStepId, optional
  // outputs[]) rather than a small in-place patch.

  server.registerTool(
    "add_pipeline_step",
    {
      title: "Add pipeline step",
      description:
        "Append a transform step to a pipeline. `type` is one of rename/filter/join/compute/" +
        "groupBy/cast/select/limit/sort/aggregate/datebucket/pivot/window/unpivot/dedupe/fillnull/" +
        "stringops/union/lookup/assert/upsertsource/convertformat/analyzewithai/generatetext; `config` shape is " +
        "keyed by `type` (e.g. limit → {count}, select → {fields:[…]}, sort → {sortBy:[{field,direction}]}, " +
        "compute → " +
        COMPUTE_EXPRESSION_DOC +
        "; " +
        "datebucket → {field, granularity: 'day'|'week'|'month'|'quarter'|'year', outputColumn?} " +
        "— floors `field` to the start of the granularity bucket in UTC, writing the result to " +
        "`outputColumn` if given, else overwriting `field` in place; " +
        "pivot → {index: string[], column, values, agg: 'sum'|'count'|'avg'|'min'|'max'|'first'} " +
        "— groups rows by `index`, and for each distinct value of `column` emits an output column " +
        "named `<values>_<value>` holding `agg` applied to `values` for that group+value; the " +
        "dynamic `<values>_<value>` columns are data-dependent and do NOT appear in " +
        "analyze_pipeline's output schema — only the `index` fields do; " +
        "window → {partitionBy: string[], orderBy: [{field,direction}], " +
        "function: 'row_number'|'rank'|'dense_rank'|'running_sum'|'lag'|'lead'|'rolling_avg'|" +
        "'rolling_sum'|'rolling_min'|'rolling_max'|'rolling_count', field?, " +
        "outputColumn, offset?, frameSize?, frameUnit?: 'rows'|'days'} — partitions rows by `partitionBy`, orders each partition by " +
        "`orderBy`, and appends `outputColumn` per row (row count is preserved, unlike pivot). " +
        "`field` is required by running_sum/lag/lead and every rolling_* function (ignored by the " +
        "rank family); `offset` (default 1) is used by lag/lead only. The rolling_* functions " +
        "aggregate a TRAILING frame (the current row plus earlier rows, never later ones) of " +
        "`field` within the partition: `frameSize` (integer 1..1000, required) with `frameUnit` " +
        "'rows' (default: the current row and the frameSize-1 rows before it) or 'days' (every " +
        "partition row whose single ascending `orderBy` key, read as a UTC date, lies within " +
        "[d-(frameSize-1), d]; gaps are not filled, same-date rows share one value, a null or " +
        "unparseable date gives null). `orderBy` is required (non-empty) for rolling_*. Leading " +
        "partial frames emit a value over the rows available; null and non-numeric values are " +
        "skipped (not counted as 0), so avg/sum/min/max over no values is null and rolling_count " +
        "is 0. `outputColumn`'s type is statically knowable and " +
        "DOES appear in analyze_pipeline's output schema — integer for row_number/rank/dense_rank/" +
        "rolling_count, float for running_sum and the other rolling_* functions, same type as " +
        "`field` for lag/lead); " +
        "unpivot → {idVars: string[], valueVars: string[], varName?, valueName?} — the inverse of " +
        "pivot: for each input row, emits one output row per `valueVars` entry, carrying `idVars` " +
        "unchanged plus `varName` (default 'variable') = the source column's name and `valueName` " +
        "(default 'value') = that column's cell value. Row count multiplies: (input rows) * " +
        "(valueVars length). Unlike pivot, unpivot's output schema is fully static and DOES appear " +
        "in analyze_pipeline's output schema — idVars (types carried through) + varName (string) + " +
        "valueName (the common type of valueVars if uniform, else string); " +
        "dedupe → {keys: string[], keep?: 'first'|'last'} — removes duplicate rows. Empty `keys` " +
        "(default) compares whole rows (distinct); non-empty `keys` compares only those fields' " +
        "values. `keep` (default 'first') selects which occurrence survives — 'first' or 'last' by " +
        "original row order; only the literal 'last' selects last-occurrence, anything else falls " +
        "back to 'first'. Output preserves the relative order of kept rows. Pure row filter — output " +
        "schema equals input schema (identity, like limit); " +
        "fillnull → {columns: string[], strategy: 'constant'|'forwardFill'|'mean'|'median'|'mode', " +
        "value?: string} — replaces only null cells (missing key or explicit null) in `columns`; " +
        "non-null cells and unlisted columns pass through unchanged. `constant` fills with `value` " +
        "(required for this strategy, fails otherwise); `forwardFill` carries the last non-null " +
        "value seen so far per column in original row order (a leading null run stays null); " +
        "`mean`/`median`/`mode` compute one value per column over the batch's non-null values " +
        "(mean/median coerce numerically, non-numeric values excluded; mode uses raw values, ties " +
        "broken by first-encountered order) and use it to fill every null cell in that column — an " +
        "all-null column stays null, never a hard failure. Schema-preserving — output schema equals " +
        "input schema (identity, like cast); " +
        "stringops → {operation: 'trim'|'upper'|'lower'|'split'|'extractRegex'|'concat', field, " +
        "outputColumn, pattern?, separator?, index?, fields?} — a per-value column transform " +
        "writing a derived string to `outputColumn` (row count unchanged; distinct from the " +
        "row-exploding `splittext` op). `outputColumn` equal to `field` overwrites the source " +
        "column in place, otherwise appends a distinct column — and DOES appear in " +
        "analyze_pipeline's output schema, typed string. `trim`/`upper`/`lower` transform `field`'s " +
        "value directly (null/absent `field` yields null). `split` splits `field`'s value by the " +
        "literal (non-regex) `separator` and takes the `index`-th segment (both required; an " +
        "out-of-bounds `index` yields null for that row). `extractRegex` extracts `pattern`'s first " +
        "capturing group from `field`'s value (`pattern` MUST contain a capturing group — fails at " +
        "execute time otherwise; no match yields null). `concat` joins `fields` (string[]) with " +
        "`separator`, treating a null/missing field as an empty string (never whole-output null) — " +
        "`field` is unused by concat. An unsupported `operation` fails at execute time naming the " +
        "six supported values; " +
        "union → {secondaryInput: {kind:'source',dataSourceId} | {kind:'lane',stepId}, " +
        "mode: 'byPosition'|'byName'} — the second async/repo-touching op (like join): " +
        "`secondaryInput.kind:'source'` resolves `dataSourceId` as a second DataSource (pipeline " +
        "ACL is the gate, mirroring join); `kind:'lane'` resolves another step's already-evaluated " +
        "rows within the SAME pipeline (no DataSource lookup, no ACL check — same-pipeline " +
        "membership is the whole gate; a stepId belonging to another pipeline, or forming a cycle " +
        "with this step's own ancestors, is rejected at write time). Either way the resolved rows " +
        "stack onto the current row set. `byPosition` (default) appends rows as-is with no column " +
        "reconciliation — use when both sides share identical columns. `byName` unions the two " +
        "sides' column sets (derived from each side's first row) and backfills a column missing on " +
        "either side with null for that side's rows. Row count is additive; output schema is the " +
        "input schema followed by the secondary's extra columns when the secondary's schema is " +
        "known to analyze (a lane, or a data source with an inferred schema; a timestamp/numeric " +
        "type clash on a shared column is reported as a step error); with an unconfigured or " +
        "schema-less data-source secondary it is a best-effort passthrough — verify the union's " +
        "actual shape with preview/run rather than trusting the analyzed schema. A missing/unresolvable " +
        "`secondaryInput` or an unrecognized `mode` fails at execute time naming the problem. " +
        "There is NO legacy flat `otherDataSourceId` field — a config carrying it is rejected " +
        "outright, not silently upgraded; " +
        "lookup → {secondaryInput: {kind:'source',dataSourceId} | {kind:'lane',stepId}, sourceKey, " +
        "lookupKey, columns: string[]} — a constrained single-key left-join against the resolved " +
        "second input (same `secondaryInput` semantics as union above), bringing in only the named " +
        "`columns` (every other field from the second input is dropped). For each row, `sourceKey`'s " +
        "value is matched against `lookupKey` on the second input's rows; a match brings in " +
        "`columns`' values, overwriting any colliding field on the current row; multiple matches " +
        "use only the first (no row multiplication); no match null-fills `columns` (row preserved " +
        "— a true left join, row count never changes). `columns` DOES appear in analyze_pipeline's " +
        "output schema, appended typed string as a documented best-effort. A missing/unresolvable " +
        "`secondaryInput` fails at execute time naming the problem. There is NO legacy flat " +
        "`referenceDataSourceId` field — a config carrying it is rejected outright; " +
        "join → {secondaryInput: {kind:'source',dataSourceId} | {kind:'lane',stepId}, joinKey, " +
        "joinType: 'inner'|'left'} — a key-based join of the current rows (left) with the resolved " +
        "second input (right; same `secondaryInput` semantics as union above). `joinKey` is matched " +
        "on BOTH sides, so it must exist as a field on each. `inner` keeps only rows whose key " +
        "matches on both sides; `left` keeps every current row, and an unmatched row carries no " +
        "right-side columns. Right-side columns that collide with a current-row column arrive as " +
        "`right_<name>`. Any other `joinType` fails at execute time. There is NO legacy flat " +
        "`rightDataSourceId` field — a config carrying it is rejected outright; " +
        "assert → {rules: [{kind, field?, params, severity}]} — evaluates data-trustworthiness " +
        "rules against the rows at this step's position and records one pass/fail result per rule " +
        "(row data itself passes through unchanged; results surface later via " +
        "get_workspace_context's lastRunAssertions). Six v1 `kind`s, each with its own required " +
        "`field`/`params` shape (validated client-side by a dedicated Zod schema BEFORE any " +
        "network call — an invalid rule shape is rejected with no request reaching the backend): " +
        "notNull {field} — fails if `field` is null/absent on any row (params: {}); " +
        "unique {field} — fails if any two rows share the same non-null `field` value (params: {}); " +
        "range {field, params: {min?, max?}} — fails if `field`'s numeric value falls outside the " +
        "given bound(s) (at least one of min/max required); " +
        "rowCountMin {params: {count}} / rowCountMax {params: {count}} — dataset-level row-count " +
        "checks; `field` is NOT used and must be omitted for these two kinds; " +
        "regex {field, params: {pattern}} — fails if `field`'s value doesn't match `pattern` " +
        "(partial match, like String.find). Every rule additionally requires `severity`: " +
        '"warn" or "error"; ' +
        "upsertsource → {target: {kind:'newSource', name} | {kind:'existingSource', dataSourceId}, " +
        "mode?: 'append'|'replace'} — a TERMINAL step (HEL-1098) that writes this step's input " +
        "rows to a `dataset` source instead of passing rows downstream. `target.kind:'newSource'` " +
        "creates a brand-new dataset source named `name` at run time; `target.kind:'existingSource'` " +
        "writes into an already-existing dataset identified by `dataSourceId` (must be a `dataset`-kind " +
        "source the pipeline owner owns; a CSV/REST/SQL/content source is rejected with a 422 naming it). `mode` (default " +
        "'append' when omitted) selects 'append' (adds rows to the target's existing data) or " +
        "'replace' (atomically overwrites the target's data entirely — irreversible, use with " +
        "care). IMPORTANT ownership rule: an `existingSource` target must be a dataset OWNED BY THE " +
        "PIPELINE OWNER, never the calling agent's own identity — an agent acting on a pipeline it " +
        "was only granted editor access to (not owned) will get a 'not found' rejection for a " +
        "dataset it itself owns if that dataset isn't ALSO owned by the pipeline's owner; this " +
        "mirrors the identical-'not found' response for a genuinely nonexistent dataset id (no " +
        "distinguishable cross-tenant existence oracle). A target that would close a WRITE-then-READ " +
        "cycle — this pipeline (or another pipeline reachable through the caller's visible graph) " +
        "already reads from the target dataset upstream — is rejected at write time with a named " +
        "400 identifying the cycle, never silently accepted or generically failed; retarget to a " +
        "dataset outside the cycle instead. Malformed `target`/`mode` (wrong shape, unrecognized " +
        "`target.kind`, or a `mode` outside append/replace) is a named 400 at write time, not a " +
        "silent default; " +
        "convertformat → {field, from, to, outputField?} — a 1:1 row transform: converts `field`'s " +
        "value from format `from` to format `to`, writing the result to `outputField` (defaults to " +
        "`field`, overwriting it in place). Supported `from`->`to` pairs: csv->json, json->csv, " +
        "text->markdown, markdown->text (any other pair, including `from == to`, is rejected with a " +
        "named 400 at write time). `field` must be a `string-body` column. Output schema is the " +
        "input schema with `outputField` set/added as `string-body` — row count is unchanged; " +
        "analyzewithai → {inputField, instruction, outputSchema: [{name, type}]} — for EVERY row, " +
        "sends `instruction` plus `inputField`'s content to Claude and appends the declared " +
        "`outputSchema` columns, strictly enforced against the model's response (a non-conforming " +
        "response — missing/extra key, wrong JSON type, malformed JSON, or trailing content — fails " +
        "the WHOLE run with a named reason; a response is never partially applied). `inputField` " +
        "must be a `string`/`string-body` column. `outputSchema` is an ORDERED array of 1-50 " +
        "`{name, type}` entries — `type` is one of 'string'|'integer'|'float'|'boolean' (a strict " +
        "subset; timestamp/string-body/binary-ref are not supported since a model cannot reliably " +
        "produce them); names must be non-empty, unique, and not equal to `inputField`. With no " +
        "`ANTHROPIC_API_KEY` configured server-side, the pipeline still saves/analyzes normally but " +
        "a RUN fails at this step naming 'ai-unavailable' — this op is never auto-run (see the " +
        "cost/cheapness verdict from analyze_pipeline). Analyze never calls the model — the output " +
        "schema shown by analyze_pipeline is exactly `outputSchema`'s declared names/types, appended " +
        "to the input schema in declared order, and never reflects an actual model response. Use " +
        "analyze_pipeline to " +
        "see each step's resulting output columns; " +
        "generatetext → {inputField, instruction, outputField} — for EVERY row (one model call " +
        "per row, sequentially — never batched or collapsed into a single call), sends " +
        "`instruction` plus `inputField`'s content to Claude and writes the raw response text to " +
        "`outputField` (unlike analyzewithai, there is no declared schema to enforce — the " +
        "deliverable IS free-form prose). `outputField` does NOT default to `inputField`, unlike " +
        "convertformat — an explicit, non-empty `outputField` is required at write time (empty/ " +
        "absent inputField/instruction/outputField is a named 400), since silently overwriting " +
        "the summarized source would destroy it; naming an EXISTING column still overwrites it, " +
        "documented. `inputField` must be a `string`/`string-body` column. With no " +
        "`ANTHROPIC_API_KEY` configured server-side, the pipeline still saves/analyzes normally " +
        "but a RUN fails at this step naming 'ai-unavailable' — this op is never auto-run (see " +
        "the cost/cheapness verdict from analyze_pipeline, reason code 'ai-step'). Analyze never " +
        "calls the model — the output schema shown by analyze_pipeline is the input schema with " +
        "`outputField` added/replaced as `string-body`, and never reflects an actual model " +
        "response. A blank (empty or whitespace-only) model response fails the run naming " +
        "'response-empty' rather than writing an empty cell. Use analyze_pipeline to see each " +
        "step's resulting output columns. Optional parentStepId (HEL-907 task 3.3) " +
        "splices the new step in directly after that EXISTING step id, branching a NEW tail off " +
        "any existing node -- absent extends the trunk (unchanged default). Optional rootId " +
        "(HEL-913 task 9.5, multi-root only) is the alternative anchor: for a PARENTLESS step, " +
        "names WHICH root's trunk to extend -- mutually exclusive with parentStepId (both -> " +
        "400); on a single-root pipeline neither is needed (unambiguous by construction). With " +
        "MORE than one root and neither parentStepId nor rootId given, the backend refuses with " +
        "a named 400 rather than silently picking a root. PLACEMENT (HEL-1069): the default " +
        "placement SPLICES -- the new step becomes the anchor's only child and every existing " +
        "child of the anchor is re-parented under it. Choose explicitly via attachAsTail: " +
        "true = add a new SIBLING lane off parentStepId, nothing moves (requires parentStepId; " +
        "rejected with rootId or no anchor); false = deliberately splice-insert in the middle of a " +
        "chain (existing children move under the new step; the result's reparentedStepIds lists " +
        "them); omitted = safe default -- if the insert would re-parent any existing step it " +
        "fails with an error naming those steps and NOTHING is written, so a second branch off " +
        "the same node can never silently demote the first. An anchor with no children (e.g. the " +
        "last step of a chain) simply appends. rootId with no position appends at THAT root's trunk " +
        "tail (guarded only if the trunk-last step already has children); to append after a " +
        "specific step use parentStepId.",
      inputSchema: {
        pipelineId: z.string().min(1),
        type: z.string().min(1),
        config: z.record(z.string(), z.unknown()).default({}),
        parentStepId: z.string().min(1).optional(),
        rootId: z.string().min(1).optional(),
        attachAsTail: z.boolean().optional(),
      },
    },
    ({ pipelineId, type, config, parentStepId, rootId, attachAsTail }) =>
      guarded(() =>
        addPipelineStepHandler(api, {
          pipelineId,
          type,
          config,
          parentStepId,
          rootId,
          attachAsTail,
        }),
      ),
  );

  // HEL-907 task 3.4: create_pipeline_from_shape REMOVED from here (no alias) -- replaced by
  // add_outputs_from_shape(pipelineId, stepId?, shapeId, params, outputName, outputKind?) in
  // tools/pipelines.ts (registerPipelineTools), which expands a shape onto an EXISTING
  // pipeline node instead of always creating a brand-new pipeline.
}
