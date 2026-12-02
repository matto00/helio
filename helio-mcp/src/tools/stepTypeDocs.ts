/**
 * HEL-1766: the per-step-type config contract an agent writes a step from, one entry per step type the backend
 * registry marks authorable (`PipelineStepKind.Authorable`; pinned by `shared-test-fixtures/pipeline-steps/
 * step-type-contract.json`, which `StepTypeContractSeamSpec` asserts against the backend). Step-writing tool
 * descriptions are built from these entries behind a short prefix (the type list plus a pointer to
 * `describe_step_type`), and the `describe_step_type` tool returns one entry on its own, so a client that truncates
 * a long description still reaches every contract.
 */

import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { CallToolResult } from "@modelcontextprotocol/sdk/types.js";
import { z } from "zod";
import { COMPUTE_EXPRESSION_DOC } from "./computeExpression.js";
import { STEP_TYPE_EXAMPLES } from "./stepTypeExamples.js";

const DOCS_BEFORE_EXAMPLES: Record<string, string> = {
  filter:
    "filter → {combinator?: 'AND'|'OR', conditions: [{field, operator, value?}]} — keeps only the " +
    "rows that satisfy the conditions, combined by `combinator` (default 'AND'; an empty `conditions`" +
    " keeps every row). `operator` MUST be exactly one of '=', '!=', '>', '>=', '<', '<=', " +
    "'contains', 'is null', 'is not null' — compared exactly, case and spacing included; there are NO" +
    " aliases or word forms, and any other operator is rejected with a 422 naming " +
    "`conditions[i].operator`. `value` is a string and is OMITTED for 'is null' / 'is not null'. '>'," +
    " '>=', '<', '<=' compare numerically (a side that is not a number never matches); '=' / '!=' " +
    "compare numerically when the row's value is numeric and as text otherwise; 'contains' is a " +
    "substring test. The config MUST be `{combinator, conditions}`: a flat `{field, operator, value}`" +
    " is rejected with a 422 (those three keys belong inside each `conditions[]` entry).",
  rename:
    "rename → {renames: {oldName: newName, …}} — renames each listed column; a column not present in " +
    "a row is skipped and every other column passes through unchanged. Every value must be a string " +
    "(a non-string value is a 422).",
  cast:
    "cast → {casts: {column: target, …}} — converts each listed column's values to `target`, one of " +
    "string, integer, long, float, double, number, boolean, date, timestamp (any other target is " +
    "rejected with a 422 naming it). A value that cannot be converted becomes null; null stays null.",
  aggregate:
    "aggregate → {groupBy: [{name, type}], aggregations: [{alias, fn, field, p?}]} — emits one row " +
    "per distinct combination of the `groupBy` columns (`type` is informational; an empty `groupBy` " +
    "collapses every row into one group), with one column per aggregation named `alias` holding `fn` " +
    "applied to `field`. `fn` is one of sum, avg, min, max, count, median, percentile, " +
    "count_distinct; 'percentile' REQUIRES `p` (0-100) and `p` is invalid for every other fn. Output " +
    "columns are the `groupBy` names plus the aliases.",
  splittext:
    "splittext → {field, mode?: 'paragraph'|'heading', headingLevel?: number, indexField?: string} — " +
    "a ROW-EXPLODING text op: splits the `string-body` column `field` into one output row per segment" +
    " (a row whose `field` is null or absent is dropped). `mode` (default 'paragraph') splits on " +
    "blank lines, or on Markdown headings of `headingLevel` (default 1) when 'heading'; any other " +
    "mode is rejected. Every other column passes through unchanged, `field` holds the segment text, " +
    "and `indexField` (default 'segmentIndex') holds the segment's 0-based position.",
  extractheadings:
    "extractheadings → {field, indexField?: string, levelField?: string} — a ROW-EXPLODING text op: " +
    "scans the `string-body` column `field` for Markdown ATX heading lines and emits one output row " +
    "per heading found (a row with none, or a null/absent `field`, yields no rows). Every other " +
    "column passes through unchanged, `field` holds the heading's title text, `indexField` (default " +
    "'headingIndex') its 0-based position among the headings found and `levelField` (default " +
    "'headingLevel') its level 1-6.",
  chunkbytokencount:
    "chunkbytokencount → {field, targetTokenCount?: number, encoding?: 'o200k_base'|'cl100k_base', " +
    "indexField?: string, tokenCountField?: string} — a ROW-EXPLODING text op: encodes the " +
    "`string-body` column `field` with the BPE `encoding` (default 'o200k_base'; any other value is " +
    "rejected) and emits one output row per chunk of at most `targetTokenCount` tokens (default 500, " +
    "minimum 1; the last chunk holds the remainder). Every other column passes through unchanged, " +
    "`field` holds the decoded chunk text, `indexField` (default 'chunkIndex') the chunk's 0-based " +
    "position and `tokenCountField` (default 'tokenCount') its exact token count; an empty or null " +
    "`field` yields no rows.",
  limit:
    "limit → {count} — keeps the first `count` rows in the input's order; a `count` of 0 or less " +
    "keeps EVERY row (it does not mean zero rows).",
  select:
    "select → {fields:[…]} — keeps only the listed columns; a listed field a row does not have is " +
    "skipped.",
  sort:
    "sort → {sortBy:[{field,direction}]} — a stable multi-key sort; `direction` is 'asc' (default) or " +
    "'desc'. Numbers (and numeric-looking text) order numerically, other values as text, and nulls " +
    "always sort last in both directions.",
  compute: "compute → " + COMPUTE_EXPRESSION_DOC,
  datebucket:
    "datebucket → {field, granularity: 'day'|'week'|'month'|'quarter'|'year', outputColumn?} " +
    "— floors `field` to the start of the granularity bucket in UTC, writing the result to " +
    "`outputColumn` if given, else overwriting `field` in place",
  pivot:
    "pivot → {index: string[], column, values, agg: 'sum'|'count'|'avg'|'min'|'max'|'first'} " +
    "— groups rows by `index`, and for each distinct value of `column` emits an output column " +
    "named `<values>_<value>` holding `agg` applied to `values` for that group+value; the " +
    "dynamic `<values>_<value>` columns are data-dependent and do NOT appear in " +
    "analyze_pipeline's output schema — only the `index` fields do",
  window:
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
    "`field` for lag/lead)",
  unpivot:
    "unpivot → {idVars: string[], valueVars: string[], varName?, valueName?} — the inverse of " +
    "pivot: for each input row, emits one output row per `valueVars` entry, carrying `idVars` " +
    "unchanged plus `varName` (default 'variable') = the source column's name and `valueName` " +
    "(default 'value') = that column's cell value. Row count multiplies: (input rows) * " +
    "(valueVars length). Unlike pivot, unpivot's output schema is fully static and DOES appear " +
    "in analyze_pipeline's output schema — idVars (types carried through) + varName (string) + " +
    "valueName (the common type of valueVars if uniform, else string)",
  dedupe:
    "dedupe → {keys: string[], keep?: 'first'|'last'} — removes duplicate rows. Empty `keys` " +
    "(default) compares whole rows (distinct); non-empty `keys` compares only those fields' " +
    "values. `keep` (default 'first') selects which occurrence survives — 'first' or 'last' by " +
    "original row order; only the literal 'last' selects last-occurrence, anything else falls " +
    "back to 'first'. Output preserves the relative order of kept rows. Pure row filter — output " +
    "schema equals input schema (identity, like limit)",
  fillnull:
    "fillnull → {columns: string[], strategy: 'constant'|'forwardFill'|'mean'|'median'|'mode', " +
    "value?: string} — replaces only null cells (missing key or explicit null) in `columns`; " +
    "non-null cells and unlisted columns pass through unchanged. `constant` fills with `value` " +
    "(required for this strategy, fails otherwise); `forwardFill` carries the last non-null " +
    "value seen so far per column in original row order (a leading null run stays null); " +
    "`mean`/`median`/`mode` compute one value per column over the batch's non-null values " +
    "(mean/median coerce numerically, non-numeric values excluded; mode uses raw values, ties " +
    "broken by first-encountered order) and use it to fill every null cell in that column — an " +
    "all-null column stays null, never a hard failure. Schema-preserving — output schema equals " +
    "input schema (identity, like cast)",
  stringops:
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
    "six supported values",
  union:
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
    "outright, not silently upgraded",
  lookup:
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
    "`referenceDataSourceId` field — a config carrying it is rejected outright",
  join:
    "join → {secondaryInput: {kind:'source',dataSourceId} | {kind:'lane',stepId}, joinKey, " +
    "joinType: 'inner'|'left'} — a key-based join of the current rows (left) with the resolved " +
    "second input (right; same `secondaryInput` semantics as union above). `joinKey` is matched " +
    "on BOTH sides, so it must exist as a field on each. `inner` keeps only rows whose key " +
    "matches on both sides; `left` keeps every current row, and an unmatched row carries no " +
    "right-side columns. Right-side columns that collide with a current-row column arrive as " +
    "`right_<name>`. Any other `joinType` fails at execute time. There is NO legacy flat " +
    "`rightDataSourceId` field — a config carrying it is rejected outright",
  assert:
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
    '"warn" or "error"',
  upsertsource:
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
    "silent default",
  convertformat:
    "convertformat → {field, from, to, outputField?} — a 1:1 row transform: converts `field`'s " +
    "value from format `from` to format `to`, writing the result to `outputField` (defaults to " +
    "`field`, overwriting it in place). Supported `from`->`to` pairs: csv->json, json->csv, " +
    "text->markdown, markdown->text (any other pair, including `from == to`, is rejected with a " +
    "named 400 at write time). `field` must be a `string-body` column. Output schema is the " +
    "input schema with `outputField` set/added as `string-body` — row count is unchanged",
  analyzewithai:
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
    "see each step's resulting output columns",
  generatetext:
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
    "step's resulting output columns.",
};

/** Every entry ends with one example config the backend accepts (`stepTypeExamples.ts`, fixture-checked), so the lookup
 *  always shows a shape to copy. A trailing `;` or space of a moved-verbatim fragment is dropped before the example. */
export const STEP_TYPE_DOCS: Record<string, string> = Object.fromEntries(
  Object.entries(DOCS_BEFORE_EXAMPLES).map(([type, doc]) => {
    const example = STEP_TYPE_EXAMPLES[type];
    if (example === undefined)
      throw new Error(`step type '${type}' has no example in stepTypeExamples.ts`);
    const end = doc.replace(/[;\s]+$/, "");
    return [type, `${end}${/[.!?]$/.test(end) ? "" : "."} Example: ${JSON.stringify(example)}`];
  }),
);

const STEP_TYPE_NAMES = Object.keys(STEP_TYPE_DOCS).sort();

/**
 * The beginning of every step-writing tool description: the step types (spelled as the backend accepts them) and
 * the pointer to the lookup. A client that truncates a long description still shows both; the test holds it to the
 * client description limit (HEL-1766).
 */
export const STEP_TYPES_PREFIX =
  `Step types: ${STEP_TYPE_NAMES.join(", ")}. Call describe_step_type({type}) for any type's ` +
  `full config contract (keys, allowed values, example), e.g. describe_step_type({type: "filter"}). `;

/** Every per-type contract, in one paragraph, for the descriptions that have always carried them. */
export const STEP_CONFIG_CATALOGUE = Object.values(STEP_TYPE_DOCS).join("; ");

export function describeStepType(type: string): CallToolResult {
  // Own keys only: "toString", "constructor" or "__proto__" must read as unknown, never as an inherited member.
  const doc = Object.prototype.hasOwnProperty.call(STEP_TYPE_DOCS, type)
    ? STEP_TYPE_DOCS[type]
    : undefined;
  if (doc === undefined) {
    return {
      content: [
        {
          type: "text",
          text: `Unknown step type '${type}'. Known step types: ${STEP_TYPE_NAMES.join(", ")}.`,
        },
      ],
      isError: true,
    };
  }
  return { content: [{ type: "text", text: doc }] };
}

export function registerStepTypeDocTools(server: McpServer): void {
  server.registerTool(
    "describe_step_type",
    {
      title: "Describe a pipeline step type",
      description:
        "Read-only. Returns the full config contract of one pipeline step type: the keys `config` takes, " +
        "every allowed value (for filter, every supported operator and the {combinator, conditions} shape), " +
        "defaults, and an example. Use it before add_pipeline_step / update_pipeline_step / propose_pipeline " +
        "so the config is right the first time. An unknown type returns an error listing the known types.",
      inputSchema: { type: z.string().min(1) },
      annotations: { readOnlyHint: true },
    },
    ({ type }) => describeStepType(type),
  );
}
