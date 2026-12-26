// HEL-2286: how the slice records load failures (design.md D1, D2, D5, D6).
import { configureStore } from "@reduxjs/toolkit";

import {
  appendSourceRows,
  fetchDatasetSchema,
  fetchSourceRows,
} from "../services/dataSourceService";
import { deferred, httpError, nameSchema, page, row } from "../test/datasetRowsFixtures";
import type { RowListResponse } from "../types/dataSource";
import { datasetLoadErrorText, type DatasetLoadError } from "./datasetRowsShared";
import {
  appendDatasetRow,
  datasetRowsReducer,
  fetchDatasetRowsPage,
  fetchDatasetSchemaThunk,
  pushCursorStack,
  refetchConflict,
} from "./datasetRowsSlice";

jest.mock("../services/dataSourceService", () => ({
  fetchDatasetSchema: jest.fn(),
  fetchSourceRows: jest.fn(),
  patchSourceRow: jest.fn(),
  deleteSourceRow: jest.fn(),
  appendSourceRows: jest.fn(),
}));

const rowsMock = jest.mocked(fetchSourceRows);
const sourceId = "src-1";

function setup() {
  const store = configureStore({ reducer: { datasetRows: datasetRowsReducer } });
  return { store, source: () => store.getState().datasetRows.bySource[sourceId] };
}

const conflict = { sourceId, rowId: "r1", action: "edit" as const };

beforeEach(() => {
  jest.clearAllMocks();
  rowsMock.mockReset();
});

describe("datasetRows load failures", () => {
  it("knows whether the rows have been answered", async () => {
    const { store, source } = setup();
    rowsMock.mockRejectedValueOnce(httpError(500));
    await store.dispatch(fetchDatasetRowsPage({ sourceId }));
    expect(source().rowsLoaded).toBe(false);
    expect(source().rowsError).toEqual({ kind: "error", reason: null, during: "load" });

    rowsMock.mockResolvedValueOnce(page([]));
    await store.dispatch(fetchDatasetRowsPage({ sourceId }));
    expect(source().rowsLoaded).toBe(true);
    expect(source().rowsError).toBeNull();
  });

  it("keeps a reason for a 4xx answer only", async () => {
    const { store, source } = setup();
    rowsMock.mockRejectedValueOnce(httpError(429, "Too many requests"));
    await store.dispatch(fetchDatasetRowsPage({ sourceId, during: "next" }));
    expect(source().rowsError).toEqual({
      kind: "error",
      reason: "Too many requests",
      during: "next",
    });

    rowsMock.mockRejectedValueOnce(httpError(503, "Internal server error"));
    await store.dispatch(fetchDatasetRowsPage({ sourceId }));
    expect(source().rowsError?.reason).toBeNull();

    rowsMock.mockRejectedValueOnce(httpError(400));
    await store.dispatch(fetchDatasetRowsPage({ sourceId }));
    expect(source().rowsError?.reason).toBeNull();
  });

  it("ignores the failure of a request that a newer one overtook", async () => {
    const { store, source } = setup();
    const older = deferred<RowListResponse>();
    rowsMock.mockReturnValueOnce(older.promise);
    const first = store.dispatch(fetchDatasetRowsPage({ sourceId }));
    rowsMock.mockResolvedValueOnce(page([row("r1", "one")]));
    await store.dispatch(fetchDatasetRowsPage({ sourceId }));

    older.reject(httpError(500));
    await first;

    expect(source().rowsError).toBeNull();
    expect(source().rowsStatus).toBe("succeeded");
  });

  it("ignores the failure of an overtaken schema request", async () => {
    const { store, source } = setup();
    const older = deferred<never>();
    jest.mocked(fetchDatasetSchema).mockReturnValueOnce(older.promise);
    const first = store.dispatch(fetchDatasetSchemaThunk({ sourceId }));
    jest.mocked(fetchDatasetSchema).mockResolvedValueOnce(nameSchema);
    await store.dispatch(fetchDatasetSchemaThunk({ sourceId }));

    older.reject(httpError(500));
    await first;

    expect(source().schemaError).toBeNull();
    expect(source().schemaStatus).toBe("succeeded");
  });

  it.each([
    ["succeeds", () => rowsMock.mockResolvedValueOnce(page([row("r1", "one")]))],
    ["fails", () => rowsMock.mockRejectedValueOnce(httpError(500))],
  ])(
    "a Next that is running when a conflict re-read %s is still the latest page request",
    async (_outcome, arrangeReread) => {
      const { store, source } = setup();
      const next = deferred<RowListResponse>();
      rowsMock.mockReturnValueOnce(next.promise);
      const pending = store.dispatch(fetchDatasetRowsPage({ sourceId, cursor: 1, during: "next" }));
      arrangeReread();
      await store.dispatch(refetchConflict(conflict));
      expect(source().rowsStatus).toBe("loading");

      next.reject(httpError(500));
      await pending;

      expect(source().rowsError?.during).toBe("next");
      expect(source().rowsStatus).toBe("failed");
    },
  );

  it("records a failed conflict re-read for its row, and drops it when that row is read", async () => {
    const { store, source } = setup();
    rowsMock.mockRejectedValueOnce(httpError(500));
    await store.dispatch(refetchConflict(conflict));
    expect(source().rowsError).toEqual({
      kind: "error",
      reason: null,
      during: "after-conflict",
      rowId: "r1",
    });

    rowsMock.mockResolvedValueOnce(page([row("r2", "two")]));
    await store.dispatch(refetchConflict({ ...conflict, rowId: "r2" }));
    expect(source().rowsError?.rowId).toBe("r1");

    rowsMock.mockResolvedValueOnce(page([row("r1", "one")]));
    await store.dispatch(refetchConflict(conflict));
    expect(source().rowsError).toBeNull();
  });

  it("goes back to page 1 in the same step as page one arrives", async () => {
    const { store, source } = setup();
    store.dispatch(pushCursorStack({ sourceId, cursor: 5 }));
    rowsMock.mockRejectedValueOnce(httpError(500));
    await store.dispatch(fetchDatasetRowsPage({ sourceId }));
    expect(source().cursorStack).toEqual([undefined, 5]);

    rowsMock.mockResolvedValueOnce(page([row("r1", "one")]));
    await store.dispatch(fetchDatasetRowsPage({ sourceId }));
    expect(source().cursorStack).toEqual([undefined]);
  });

  it("an added row whose reload fails fulfils the append", async () => {
    const { store, source } = setup();
    jest.mocked(appendSourceRows).mockResolvedValue({} as never);
    rowsMock.mockRejectedValueOnce(httpError(500));

    const result = await store.dispatch(appendDatasetRow({ sourceId, data: ["x"] }));

    expect(appendDatasetRow.fulfilled.match(result)).toBe(true);
    expect(source().rowsError?.during).toBe("after-add");
    expect(source().error).toBeNull();
  });
});

describe("datasetLoadErrorText", () => {
  const error = (over: Partial<DatasetLoadError>): DatasetLoadError => ({
    kind: "error",
    reason: null,
    during: "load",
    ...over,
  });
  const forbidden = "You don't have access to this dataset.";
  const notFound =
    "We couldn't find this dataset. It may have been deleted, or you may not have access to it.";
  const conflictFact = "This row changed since you loaded it, so your change wasn't applied.";

  it.each([
    [error({}), "rows", "Failed to load this dataset's rows."],
    [error({}), "schema", "Failed to load this dataset's schema."],
    [
      error({}),
      "schema-blocking-rows",
      "Failed to load this dataset's schema, so its rows can't be shown.",
    ],
    [error({ during: "next" }), "rows", "Failed to load the next page."],
    [error({ during: "prev" }), "rows", "Failed to load the previous page."],
    [
      error({ during: "after-add" }),
      "rows",
      "The row was added, but the rows couldn't be reloaded.",
    ],
    [
      error({ during: "after-conflict" }),
      "rows",
      `${conflictFact} Its current value couldn't be loaded.`,
    ],
    [error({ reason: "Slow down" }), "rows", "Failed to load this dataset's rows: Slow down"],
    [error({ kind: "forbidden", reason: "no" }), "rows", forbidden],
    [error({ kind: "not-found" }), "schema", notFound],
    [error({ kind: "forbidden", during: "after-add" }), "rows", `The row was added. ${forbidden}`],
    [error({ kind: "not-found", during: "after-conflict" }), "rows", `${conflictFact} ${notFound}`],
  ] as const)("%o (%s)", (input, subject, text) => {
    expect(datasetLoadErrorText(input, subject)).toBe(text);
  });
});
