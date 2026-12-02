/**
 * HEL-1129 tasks.md 1.1: the ONE place `helio-mcp`'s dataset tool descriptions source the list of
 * valid column `type` strings from -- all 7 canonical types, in the same order as the backend's
 * `DataFieldType.CanonicalWireValues`
 * (`backend/src/main/scala/com/helio/domain/model/model.scala`). `helio-mcp` is a separate npm
 * package with no dependency on `frontend/`, so this mirrors (rather than imports)
 * `frontend/src/features/sources/types/dataSource.ts`'s `CANONICAL_FIELD_TYPES` --
 * `canonicalColumnTypesDriftGuard.test.ts` cross-checks this array against the backend source
 * directly rather than trusting a hand-copied twin.
 */
export const CANONICAL_COLUMN_TYPES = [
  "string",
  "integer",
  "float",
  "boolean",
  "timestamp",
  "string-body",
  "binary-ref",
] as const;

/** Human-readable inline list for interpolation into tool descriptions, e.g. "string, integer,
 *  float, boolean, timestamp, string-body, binary-ref". */
export const CANONICAL_COLUMN_TYPES_LIST = CANONICAL_COLUMN_TYPES.join(", ");

/**
 * HEL-1771 -- the note appended to every tool description that surfaces a source's `inferredSchema`, so the
 * wording cannot drift between tools. Behavior is unchanged. For a `dataset` source `inferredSchema` is the
 * MATERIALIZED (runtime) type (`openspec/specs/schema-inference/spec.md`, "Static source schema reflects
 * materialized values"); for JSON, REST and SQL sources it is the INFERRED type (same spec, "Declared-vs-runtime
 * type divergence on the JSON, REST and SQL paths"). Other source kinds are left unclaimed.
 */
const INFERRED_SCHEMA_NOTE_LEAD =
  " Note: for a `dataset` source, `inferredSchema` reports each column's materialized (runtime) type, not " +
  "the declared one -- a declared `integer` column lists as `float` and a declared `timestamp` column lists " +
  "as `string` once the column holds values (an empty column lists its declared type). For a JSON, REST or " +
  "SQL source it is the inferred type, and a column inferred `integer` materializes as a number (Double), " +
  "`timestamp` as a string.";

export const INFERRED_SCHEMA_TYPES_NOTE =
  `${INFERRED_SCHEMA_NOTE_LEAD} A dataset's declared types come from get_dataset_schema ` +
  "(GET /api/data-sources/:id/schema).";

/** Same note for `get_dataset_schema` itself, which must not tell the agent to call itself. */
export const INFERRED_SCHEMA_TYPES_NOTE_SELF =
  `${INFERRED_SCHEMA_NOTE_LEAD} This tool returns the declared dataset types ` +
  "(GET /api/data-sources/:id/schema).";
