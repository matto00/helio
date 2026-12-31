/**
 * The shared Output-config documentation strings appended to the Output write tools' descriptions,
 * split from `outputs.ts` (HEL-1945). `outputs.ts` re-exports them, so importers keep `./outputs.js`.
 */

import { CHART_TYPES_PIPE_LIST } from "./chartTypes.js";
import { FORMAT_VOCABULARY_DOC } from "./outputFormatVocabulary.js";

/** Shared `config.compare` documentation (HEL-1274), appended to every Output-config write tool
 *  that accepts it. One constant so the wording changes in one place (`previous_run` semantics settled in HEL-1285). The backend is the sole validator. */
export const COMPARE_CONFIG_DOC =
  "Optional `config.compare` (HEL-1273) selects the history baseline get_output_history " +
  "resolves for this Output: `previous_run` (the immediately previous recorded run: thinning " +
  "never deletes an Output's newest 101 points), `1d`, `7d`, `30d` (the nearest surviving " +
  "point at or before latest minus the window; older history is thinned, so it can be earlier " +
  "than the exact target by up to one thinning bucket: 5 minutes, 1 hour or 1 day by age), " +
  "`custom:<ISO-8601 duration>` (positive, days/hours/minutes/seconds, e.g. `custom:P2D` or " +
  "`custom:PT6H`, at most 365 days), or null for none. Anything else is rejected by the " +
  "backend with a 400; this tool does not validate it.";

/** Per-kind `config` key set and `aggregation` shapes (HEL-1313), appended to every Output-config
 *  write tool. Mirrors the backend's `OutputConfigValidation.KnownKeys`, the sole validator: an
 *  unknown key or malformed aggregation is a 400 naming it. */
export const OUTPUT_CONFIG_KEYS_DOC =
  "Output `config` accepts ONLY these top-level keys (anything else is rejected with a 400 " +
  "naming the key and a did-you-mean hint; this tool does not validate it): every kind: " +
  "`fieldMapping`, `compare`, `historyPayloads`; chart: `chartType` (" +
  CHART_TYPES_PIPE_LIST +
  "), " +
  "`aggregation`, `chartOptions`, `annotation`, `referenceLines`, `referenceBands`; metric: `aggregation`, `label`, `unit`, " +
  "`format`, `conditionalFormats`; table: `columnOrder`, `columnFormats`, `columnSort`, " +
  "`columnFilters`, `pinnedColumns`, `conditionalFormats`; collection: `layout`, `format`, " +
  "`conditionalFormats`; timeline: `sort`; markdown: `content`; insight: `preset`, `prompt`, " +
  "`reads`, `refresh`, `maxSentences`, `maxChars`, `model` (and no `compare`/`historyPayloads`). " +
  "`aggregation` is null, `{ groupBy, agg, yField }` on a chart (never on a scatter, heatmap or histogram chart), " +
  "or `{ agg }` (the field comes from `fieldMapping.value`) / `{ value, agg }` on a metric; " +
  "`agg` is one of count|sum|avg|min|max and every named field a non-empty string. Chart " +
  "styling (legend, tooltip, colors) is not Output config: it lives on the panel's " +
  "`appearance.chart`. A heatmap reads `fieldMapping` `xAxis` (columns), `series` (rows) and numeric " +
  "`yAxis` (value); a histogram bins the numeric `xAxis` field. " +
  "`chartOptions` takes only these (else a 400 naming `chartOptions.<type>.<option>`; " +
  "null unsets): line `smooth`, `showPoints`, `areaFill` (booleans); bar `orientation` (vertical|horizontal), " +
  "`stacking` (none|stacked|normalized), `barGapPct` (0-100); pie `donutHolePct` (0-90), `showPercentLabels` " +
  "(boolean); scatter `sizeField`, `colorField` (strings); histogram `binCount` (whole 2-100, else automatic). " +
  "`referenceLines` is null or at most 5 `{ value, label?, tone? }` and `referenceBands` null or at " +
  "most 3 `{ from, to, label?, tone? }` with `from` less than `to` (static lines/bands on a bar, line, scatter or " +
  "histogram chart's value axis; not drawn on pie, heatmap or 100% stacked bars): `value`/`from`/`to` finite " +
  "numbers, `label` 1 to 60 characters (not blank), `tone` neutral|success|warning|error; a violation is a 400. " +
  "A key already stored on an Output may be re-sent unchanged. " +
  FORMAT_VOCABULARY_DOC;

/** `config.historyPayloads` documentation (HEL-1331), appended to `update_output`. The caps and
 *  retention mirror the backend defaults (`PayloadHistoryConfig.Defaults`); the backend is the sole
 *  validator (a non-boolean value is a 400). */
export const HISTORY_PAYLOADS_CONFIG_DOC =
  "Optional `config.historyPayloads` (boolean, off by default) opts this Output into keeping the " +
  "full rows of each real run, taking effect from the next run on, so History can show what " +
  "changed. A run over the row or byte cap keeps only its summary (no rows are stored), and so does " +
  "every live run (a schedule under 1 minute). Rows are " +
  "kept only when the PIPELINE OWNER's tier allows it (free keeps none by default). The exact " +
  "caps and per-tier retention (runs kept, max age in days) are reported by the Output's " +
  "read-only `historyPayloadLimits` field, which reflects the server's configuration. The Output's read-only " +
  "`historyPayloadsAvailable` field (on get_output/list_outputs/update_output results) reports " +
  "whether that tier keeps any rows; when false the setting is accepted but stores nothing. " +
  "Setting it to false stops storing rows but does not purge: rows already kept expire on the " +
  "normal schedule. Omit the key to leave the stored value unchanged.";

/** `config.conditionalFormats` documentation (HEL-1307), appended to `add_output`/`update_output`. The backend
 *  (`ConditionalFormats`) is the sole validator: an invalid list is a 400 naming the rule index. */
export const CONDITIONAL_FORMATS_CONFIG_DOC =
  "Optional `config.conditionalFormats` (metric, table, collection) colours values by threshold: an " +
  "ordered list (at most 20) of rules `{ op, value, value2?, tone, label?, column?, target? }`; the " +
  "first matching rule wins. `op` is one of `gt`, `gte`, `lt`, `lte`, `between` (numeric `value`; " +
  "`between` also needs `value2` >= `value`, inclusive) or `eq`, `neq` (a number or text `value`, " +
  "text compared case-insensitively after trimming). `tone` is one of `success`, `warning`, `error` " +
  "(the app's intent colours, never a free colour). `label` is optional text (max 60) used as the " +
  "tooltip and accessible name; every styled value also gets a shape glyph. On a table every rule " +
  "needs a `column` and may set `target` to `cell` (default, tints that cell) or `row` (tints the " +
  "whole row); metric and collection rules take no `column` or `target`. Rules compare the raw " +
  "(unformatted) value, so `format: percent` on 0.75 is compared as 0.75. Send `[]` or null to " +
  "clear all rules; an invalid list is a 400 naming the rule index.";

/** `insight` Output config (HEL-1740/1743), appended to `add_output`/`update_output`. Mirrors the
 *  `config` description of the backend's create-output schema; the backend is the sole validator. */
export const INSIGHT_CONFIG_DOC =
  "An `insight` Output renders a short cited narrative over other Outputs. Its `config` takes " +
  "`preset` (auto|delta|trend|leaders|summary, default auto), `prompt` (at most 2000 characters), " +
  "`reads` (`{outputs?, windows?}`: `reads.outputs` names STORED ids of other non-insight Outputs " +
  "of the same pipeline (at most 8 distinct, never the insight itself; an empty list reads no " +
  "other Output, absent means the other Outputs on the same node), `windows` at most 4 distinct of " +
  "1d|7d|30d|custom:<ISO-8601 duration up to 365 days>), `refresh` (on_run|daily|manual, default " +
  "on_run), `maxSentences` (integer 1-6, default 2), `maxChars` (integer 80-1200, default 400) " +
  "and `model` (an id GET /api/assistant-models lists as selectable; absent = the server default, " +
  "null clears it). `fieldMapping` must be empty; there is no `compare` or `historyPayloads`; " +
  "defaults are never stored and null clears a key. Creating an insight does not render it: it " +
  "renders on the next real run (`on_run`), the daily pass (`daily`) or refresh_insight. Read the " +
  "narrative with get_output_insight.";

/** The create-time restriction on `reads.outputs`, appended to the pipeline-creating and proposal
 *  tools (`PipelineCreatePreflight`). */
export const INSIGHT_CREATE_READS_DOC =
  "On a pipeline-creating call an `insight` Output's `config.reads.outputs` must be omitted or " +
  "empty: any non-empty insight `reads.outputs` is rejected (400) because a brand-new pipeline " +
  "has no stored Output to read; add the reads later with update_output.";

/** Pointer replacing the pasted known-keys / compare / conditionalFormats / insight blocks in every
 *  tool that writes Output config but does not own them (HEL-1959). The blocks live in `add_output`
 *  (`OUTPUT_CONFIG_KEYS_DOC`), `get_output_history` (`COMPARE_CONFIG_DOC`) and `update_output`
 *  (`CONDITIONAL_FORMATS_CONFIG_DOC`, `INSIGHT_CONFIG_DOC`). */
export const OUTPUT_CONFIG_POINTER_DOC =
  "Output `config`: the accepted keys per kind, aggregation shapes, chart styling, reference " +
  "lines/bands and display formats are in add_output's description, `compare` in " +
  "get_output_history's, `conditionalFormats` and insight config in update_output's. Unknown " +
  "keys are rejected with a 400; this tool does not validate config.";

/** Shorter pointer for `apply_combined_proposal`, the tightest description (HEL-1959 design D2). */
export const OUTPUT_CONFIG_SHORT_POINTER_DOC =
  "Output `config`: unknown keys are rejected with a 400; the accepted keys per kind are in " +
  "add_output's description.";

/** `add_output`'s pointer for the blocks it hands to `update_output`; keeps the creation-path fact. */
export const ADD_OUTPUT_UPDATE_POINTER_DOC =
  "The `config.conditionalFormats` rule shape and the `insight` config (preset, prompt, reads, " +
  "refresh, ...) are in update_output's description. Creating an insight does not render it: it " +
  "renders on the next real run (`on_run`), the daily pass (`daily`) or refresh_insight.";

/** `add_output`'s pointer for `config.compare`, whose semantics live in `get_output_history`. */
export const COMPARE_POINTER_DOC =
  "`config.compare` (history baseline: its accepted values are listed in get_output_history's " +
  "description): any other value is rejected by the backend with a 400; this tool does not " +
  "validate it.";

/** `update_output`'s pointer for the known keys it hands to `add_output`. Names chart `annotation`
 *  and keeps the update-path re-send rule (mcp-panel-composition-tools). */
export const UPDATE_OUTPUT_KEYS_POINTER_DOC =
  "Output `config` keys per kind (including a chart's `annotation`), aggregation shapes, chart " +
  "styling, heatmap/histogram, reference lines/bands and display formats are in add_output's " +
  "description; unknown keys are rejected with a 400. A key " +
  "already stored on an Output may be re-sent unchanged.";
