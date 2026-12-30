// HEL-2321: the pure rules of the BigQuery and Snowflake edit form.

import { refreshSource } from "../services/dataSourceService";
import { bqQuery, bqTable, snowflake } from "../test/warehouseFixtures";
import {
  buildConfigPatch,
  initEditState,
  isShapingPatch,
  type EditKey,
} from "./editSourceSettings";
import { readsTable, rereadAfterSave } from "./editWarehouseSettings";

jest.mock("../services/dataSourceService", () => ({ refreshSource: jest.fn() }));

const refreshMock = jest.mocked(refreshSource);

const patchOf = (
  source: Parameters<typeof initEditState>[0],
  values: Partial<ReturnType<typeof initEditState>>,
) =>
  buildConfigPatch(
    source,
    { ...initEditState(source), ...values },
    new Set(Object.keys(values) as EditKey[]),
  );

describe("the patch of a billed source", () => {
  it("holds only the touched keys, trimmed, with a cleared database or schema as null", () => {
    expect(
      patchOf(snowflake, { query: " SELECT 3 ", database: "  ", schema: "PUBLIC", rowCap: "" }),
    ).toEqual({
      patch: { query: "SELECT 3", database: null, schema: "PUBLIC", rowCap: null },
      errors: {},
    });
    expect(patchOf(bqTable, { table: "clicks" }).patch).toEqual({ table: "clicks" });
    expect(patchOf(bqQuery, {}).patch).toEqual({});
  });

  it("names a blank query or table and leaves it out", () => {
    expect(patchOf(bqQuery, { query: " " })).toEqual({
      patch: {},
      errors: { query: "Query is required." },
    });
    expect(patchOf(bqTable, { table: "" }).errors).toEqual({ table: "Table is required." });
  });

  it("asks for confirmation for anything but the row cap", () => {
    for (const type of ["bigquery", "snowflake"]) {
      expect(isShapingPatch({ rowCap: 5 }, type)).toBe(false);
      expect(isShapingPatch({ rowCap: 5, query: "q" }, type)).toBe(true);
    }
    expect(isShapingPatch({ database: null }, "snowflake")).toBe(true);
    expect(isShapingPatch({ table: "t" }, "bigquery")).toBe(true);
  });

  it("knows a table source from a query source", () => {
    expect([bqQuery, bqTable, snowflake].map(readsTable)).toEqual([false, true, false]);
  });
});

describe("the read after a confirmed save", () => {
  it("is asked for on Snowflake only: the server describes a BigQuery source itself", async () => {
    await rereadAfterSave(bqQuery);
    await rereadAfterSave(bqTable);
    expect(refreshMock).not.toHaveBeenCalled();
    await rereadAfterSave(snowflake);
    expect(refreshMock.mock.calls).toEqual([[snowflake.id, "snowflake"]]);
  });
});
