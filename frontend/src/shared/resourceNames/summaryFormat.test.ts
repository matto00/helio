// HEL-2042: the formatter additions the proposal review screens use (bookkeeping vs references, readable nested values,
// summary rows and nested before/after paths). A sibling of resourceNames.test.ts, which stays HEL-2041's.
import {
  EMPTY_NAME_INDEX,
  changedFieldPaths,
  createNameIndex,
  fieldPathLabel,
  formatFieldValue,
  isBookkeepingField,
  referenceKind,
  summaryFields,
} from "./index";

const UUID_A = "0b6f7a3e-1c2d-4e5f-8a9b-0c1d2e3f4a5b";
const UUID_B = "9f8e7d6c-5b4a-4392-8170-6f5e4d3c2b1a";
const named = createNameIndex([
  { id: UUID_A, kind: "output", name: "Sales Output" },
  { id: UUID_B, kind: "output", name: "Costs Output" },
  { id: "src-orders", kind: "dataSource", name: "Orders" },
]);

describe("isBookkeepingField / referenceKind", () => {
  it("flags only the bookkeeping keys, never a reference key", () => {
    for (const key of ["id", "createdAt", "updatedAt", "lastUpdated", "ownerId", "meta"]) {
      expect(isBookkeepingField(key)).toBe(true);
    }
    for (const key of ["outputId", "title", "sourceId", "name"]) {
      expect(isBookkeepingField(key)).toBe(false);
    }
  });

  it("maps a reference key to the kind it points at, else undefined", () => {
    expect(referenceKind("outputId")).toBe("output");
    expect(referenceKind("sourceId")).toBe("dataSource");
    expect(referenceKind("dataSourceId")).toBe("dataSource");
    expect(referenceKind("nodeStepId")).toBe("pipelineStep");
    expect(referenceKind("stepId")).toBe("pipelineStep");
    expect(referenceKind("parentStepId")).toBe("pipelineStep");
    expect(referenceKind("pipelineId")).toBe("pipeline");
    expect(referenceKind("dashboardId")).toBe("dashboard");
    expect(referenceKind("connectorId")).toBe("connector");
    expect(referenceKind("panelId")).toBe("panel");
    expect(referenceKind("mysteryId")).toBeUndefined();
    expect(referenceKind("title")).toBeUndefined();
  });
});

describe("formatFieldValue", () => {
  it("formats scalars and nullish values", () => {
    expect(formatFieldValue("bar")).toBe("bar");
    expect(formatFieldValue(4)).toBe("4");
    expect(formatFieldValue(true)).toBe("yes");
    expect(formatFieldValue(null)).toBe("none");
    expect(formatFieldValue(undefined)).toBe("none");
  });

  it("joins an array of scalars instead of counting it", () => {
    expect(formatFieldValue(["region", "month"])).toBe("region, month");
  });

  it("reads a rename or cast map as old → new pairs (real step config shapes)", () => {
    expect(formatFieldValue({ old_name: "new_name", a: "b" }, EMPTY_NAME_INDEX, "renames")).toBe(
      "old_name → new_name, a → b",
    );
    expect(formatFieldValue({ amount: "number" }, EMPTY_NAME_INDEX, "casts")).toBe(
      "amount → number",
    );
  });

  it("reads filter conditions from their scalar values", () => {
    const conditions = [
      { column: "status", operator: "eq", value: "open" },
      { column: "amount", operator: "gt", value: 10 },
    ];
    expect(formatFieldValue(conditions)).toBe("status eq open; amount gt 10");
  });

  it("reads groupBy / aggregations / sortBy shapes", () => {
    expect(formatFieldValue(["region"])).toBe("region");
    expect(formatFieldValue([{ column: "amount", function: "sum", alias: "total" }])).toBe(
      "amount sum total",
    );
    expect(formatFieldValue([{ column: "date", direction: "desc" }])).toBe("date desc");
  });

  it("truncates a long list at 80 characters with +N more", () => {
    const many = Array.from({ length: 30 }, (_, i) => `column_${i}`);
    const text = formatFieldValue(many);
    expect(text.length).toBeLessThanOrEqual(100);
    expect(text).toMatch(/\+\d+ more$/);
    expect(text.startsWith("column_0, column_1")).toBe(true);
  });

  it("truncates one long string at 80 characters with an ellipsis", () => {
    const text = formatFieldValue("x".repeat(200));
    expect(text.length).toBeLessThanOrEqual(81);
    expect(text.endsWith("…")).toBe(true);
  });

  it("names a join secondaryInput's source and never prints its id", () => {
    const text = formatFieldValue({ kind: "source", dataSourceId: "src-orders" }, named);
    expect(text).toContain("Kind: source");
    expect(text).toContain("Orders");
    expect(text).not.toContain("src-orders");
  });

  it("uses the type phrase for an unnamed reference and never the uuid", () => {
    const text = formatFieldValue({ kind: "source", dataSourceId: UUID_A }, EMPTY_NAME_INDEX);
    expect(text).toContain("a data source");
    expect(text).not.toContain(UUID_A);
  });

  it("reads a lane secondaryInput's proposal-local step id as 'step s2'", () => {
    expect(formatFieldValue({ kind: "lane", stepId: "s2" })).toContain("step s2");
  });

  it("drops an id key and says 'an id' for an id-shaped value under a non-reference key", () => {
    expect(formatFieldValue([{ id: UUID_A, kind: "text", column: "region" }])).toBe("text region");
    expect(formatFieldValue(UUID_A, EMPTY_NAME_INDEX, "token_ref")).toBe("an id");
    expect(formatFieldValue(UUID_A, EMPTY_NAME_INDEX, "token_ref")).not.toContain(UUID_A);
  });

  it("falls back to a count for anything deeper", () => {
    expect(formatFieldValue({ a: { b: 1 } })).not.toContain("{");
    expect(formatFieldValue([[1, 2], [3]])).not.toContain("[");
  });
});

describe("fieldPathLabel", () => {
  it("joins labels with › and writes array positions 1-based", () => {
    expect(fieldPathLabel(["config", "chartType"])).toBe("Config › Chart type");
    expect(fieldPathLabel(["config", "conditions", 0, "value"])).toBe(
      "Config › Conditions › item 1 › Value",
    );
  });
});

describe("summaryFields", () => {
  it("drops bookkeeping and nullish / empty values, labels and formats the rest", () => {
    const rows = summaryFields(
      {
        id: UUID_A,
        createdAt: "2026-01-01T00:00:00Z",
        updatedAt: "2026-01-02T00:00:00Z",
        name: "Revenue",
        chartType: "bar",
        empty: "",
        none: null,
        list: [],
        obj: {},
        count: 0,
      },
      { index: named },
    );
    expect(rows.map((r) => r.label)).toEqual(["Name", "Chart type", "Count"]);
    expect(JSON.stringify(rows)).not.toContain(UUID_A);
    expect(JSON.stringify(rows)).not.toContain("2026-01-01");
  });

  it("names a reference and never drops it as noise", () => {
    const rows = summaryFields({ outputId: UUID_A }, { index: named });
    expect(rows).toEqual([{ key: "outputId", label: "Output", value: "the Sales Output" }]);
  });

  it("uses the type phrase for an unknown reference and drops an unknown *Id key", () => {
    const rows = summaryFields(
      { outputId: UUID_B, mysteryId: UUID_A },
      { index: EMPTY_NAME_INDEX },
    );
    expect(rows).toHaveLength(1);
    expect(rows[0].value).toBe("an Output");
  });

  it("redacts secrets as hidden and honours omit", () => {
    const rows = summaryFields(
      { host: "db", password: "hunter2", skip: "me" },
      { index: EMPTY_NAME_INDEX, omit: ["skip"] },
    );
    expect(rows.find((r) => r.key === "password")?.value).toBe("hidden");
    expect(JSON.stringify(rows)).not.toContain("hunter2");
    expect(rows.find((r) => r.key === "skip")).toBeUndefined();
  });

  it("never emits a raw id at depth (controls item id, unnamed source in a nested object)", () => {
    const rows = summaryFields(
      {
        controls: [{ id: UUID_A, kind: "dropdown", column: "region" }],
        secondaryInput: { kind: "source", dataSourceId: UUID_B },
      },
      { index: EMPTY_NAME_INDEX },
    );
    const text = JSON.stringify(rows);
    expect(text).not.toContain(UUID_A);
    expect(text).not.toContain(UUID_B);
  });
});

describe("changedFieldPaths", () => {
  it("reports a nested config leaf with its path", () => {
    const rows = changedFieldPaths(
      { title: "T", config: { chartType: "bar", other: 1 } },
      { title: "T", config: { chartType: "line", other: 1 } },
      { index: EMPTY_NAME_INDEX },
    );
    expect(rows).toEqual([
      { path: ["config", "chartType"], label: "Config › Chart type", before: "bar", after: "line" },
    ]);
  });

  it("names both Outputs of a rebinding and never the ids", () => {
    const rows = changedFieldPaths(
      { config: { outputId: UUID_A } },
      { config: { outputId: UUID_B } },
      { index: named },
    );
    expect(rows).toHaveLength(1);
    expect(rows[0].before).toContain("Sales Output");
    expect(rows[0].after).toContain("Costs Output");
    expect(JSON.stringify(rows)).not.toContain(UUID_A);
    expect(JSON.stringify(rows)).not.toContain(UUID_B);
  });

  it("reports a changed array item by position, never '1 item → 1 item'", () => {
    const rows = changedFieldPaths(
      { config: { conditions: [{ column: "status", operator: "eq", value: "open" }] } },
      { config: { conditions: [{ column: "status", operator: "eq", value: "closed" }] } },
      { index: EMPTY_NAME_INDEX },
    );
    expect(rows).toHaveLength(1);
    expect(rows[0].label).toBe("Config › Conditions › item 1 › Value");
    expect(rows[0].before).toBe("open");
    expect(rows[0].after).toBe("closed");
  });

  it("reports one-sided keys as none → value and value → none", () => {
    const rows = changedFieldPaths({ a: 1 }, { b: 2 }, { index: EMPTY_NAME_INDEX });
    expect(rows).toEqual([
      { path: ["a"], label: "A", before: "1", after: "none" },
      { path: ["b"], label: "B", before: "none", after: "2" },
    ]);
  });

  it("skips bookkeeping keys at every depth", () => {
    const rows = changedFieldPaths(
      { id: "a", updatedAt: "1", config: { createdAt: "x", ownerId: "o", note: "n" } },
      { id: "b", updatedAt: "2", config: { createdAt: "y", ownerId: "p", note: "n" } },
      { index: EMPTY_NAME_INDEX },
    );
    expect(rows).toEqual([]);
  });

  it("redacts a changed secret and still reports the change", () => {
    const rows = changedFieldPaths(
      { config: { password: "old-secret" } },
      { config: { password: "new-secret" } },
      { index: EMPTY_NAME_INDEX },
    );
    expect(rows).toHaveLength(1);
    expect(JSON.stringify(rows)).not.toContain("old-secret");
    expect(JSON.stringify(rows)).not.toContain("new-secret");
  });

  it("never emits a row whose before equals its after (truncation collision)", () => {
    const prefix = "p".repeat(120);
    const rows = changedFieldPaths(
      { note: `${prefix}A` },
      { note: `${prefix}B` },
      { index: EMPTY_NAME_INDEX },
    );
    expect(rows).toHaveLength(1);
    expect(rows[0].before).not.toBe(rows[0].after);
    expect(rows[0].after).toContain("changed");
  });

  it("is deep: a change nested below maxDepth collapses to a changed row, not an object line", () => {
    const rows = changedFieldPaths(
      { a: { b: { c: { d: { e: 1 } } } } },
      { a: { b: { c: { d: { e: 2 } } } } },
      { index: EMPTY_NAME_INDEX, maxDepth: 2 },
    );
    expect(rows).toHaveLength(1);
    expect(rows[0].before).not.toBe(rows[0].after);
  });
});
