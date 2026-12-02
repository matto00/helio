/**
 * HEL-1766: one config per authorable step type that the backend accepts, quoted by every `STEP_TYPE_DOCS` entry.
 * `shared-test-fixtures/pipeline-steps/step-type-contract.json` holds the same configs under `examples`:
 * `StepTypeContractSeamSpec` runs each through the backend's write validator, and `stepTypeDocs.test.ts` asserts each
 * doc quotes the fixture's example verbatim, so an example cannot drift into one the backend rejects.
 */
export const STEP_TYPE_EXAMPLES: Record<string, unknown> = {
  aggregate: {
    groupBy: [{ name: "team", type: "string" }],
    aggregations: [{ alias: "total", fn: "sum", field: "amount" }],
  },
  analyzewithai: {
    inputField: "review",
    instruction: "Rate the sentiment",
    outputSchema: [{ name: "sentiment", type: "string" }],
  },
  assert: { rules: [{ kind: "notNull", field: "id", params: {}, severity: "error" }] },
  cast: { casts: { amount: "double", day: "timestamp" } },
  chunkbytokencount: { field: "body", targetTokenCount: 300 },
  compute: { column: "total", expression: "$price * $qty" },
  convertformat: { field: "body", from: "markdown", to: "text", outputField: "body_text" },
  datebucket: { field: "created_at", granularity: "month", outputColumn: "month" },
  dedupe: { keys: ["email"], keep: "first" },
  extractheadings: { field: "body" },
  fillnull: { columns: ["score"], strategy: "constant", value: "0" },
  filter: {
    combinator: "AND",
    conditions: [
      { field: "status", operator: "!=", value: "closed" },
      { field: "amount", operator: ">=", value: "100" },
    ],
  },
  generatetext: {
    inputField: "review",
    instruction: "Summarise in one sentence",
    outputField: "summary",
  },
  join: {
    secondaryInput: { kind: "source", dataSourceId: "SOURCE_ID" },
    joinKey: "id",
    joinType: "left",
  },
  limit: { count: 100 },
  lookup: {
    secondaryInput: { kind: "source", dataSourceId: "SOURCE_ID" },
    sourceKey: "team_id",
    lookupKey: "id",
    columns: ["team_name"],
  },
  pivot: { index: ["team"], column: "quarter", values: "revenue", agg: "sum" },
  rename: { renames: { amount: "total_amount" } },
  select: { fields: ["team", "wins"] },
  sort: { sortBy: [{ field: "wins", direction: "desc" }] },
  splittext: { field: "body", mode: "paragraph" },
  stringops: { operation: "upper", field: "name", outputColumn: "name_upper" },
  union: { secondaryInput: { kind: "source", dataSourceId: "SOURCE_ID" }, mode: "byName" },
  unpivot: { idVars: ["team"], valueVars: ["q1", "q2"], varName: "quarter", valueName: "revenue" },
  upsertsource: { target: { kind: "newSource", name: "Cleaned orders" }, mode: "append" },
  window: {
    partitionBy: ["team"],
    orderBy: [{ field: "week", direction: "asc" }],
    function: "running_sum",
    field: "points",
    outputColumn: "running_points",
  },
};
