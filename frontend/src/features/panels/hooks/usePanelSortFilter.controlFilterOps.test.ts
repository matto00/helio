import { act, renderHook } from "@testing-library/react";
import { fetchPanelPage } from "../state/panelsSlice";
import * as outputService from "../../pipelines/services/outputService";
import { usePanelSortFilter } from "./usePanelSortFilter";
import { makeOutput, makeStore, wrapper } from "../test/usePanelSortFilterHelpers";

// HEL-1190 — `composeOutputRowsFilter`/`isFilterActive` are pure logic this hook now calls
// unconditionally (even with the default `controlFilterOps = []`); preserved as REAL
// implementations via `requireActual` so every pre-existing assertion on `getOutputRows`'s exact
// `filter` argument stays correct — only `getOutputRows` itself is mocked, unchanged from before.
jest.mock("../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../pipelines/services/outputService"),
  getOutputRows: jest.fn(),
}));

const mockGetOutputRows = outputService.getOutputRows as jest.MockedFunction<
  typeof outputService.getOutputRows
>;

describe("usePanelSortFilter", () => {
  beforeEach(() => {
    jest.clearAllMocks();
  });

  // HEL-1190 design.md D3 (task 4.3) — the viewer-control composition this hook now performs.
  describe("controlFilterOps composition (HEL-1190 design.md D3, task 4.3)", () => {
    it("a control selection present at mount triggers the SAME one-time corrective fetch as a persisted in-panel default, carrying it as ops[]", async () => {
      mockGetOutputRows.mockResolvedValue({
        items: [],
        total: 0,
        offset: 0,
        limit: 200,
        materialized: true,
      });
      const store = makeStore();
      renderHook(
        () =>
          usePanelSortFilter("panel-1", "dash-1", "output-1", makeOutput(), [
            { column: "region", op: "eq", value: "east" },
          ]),
        { wrapper: wrapper(store) },
      );

      await act(async () => {
        await Promise.resolve();
      });

      expect(mockGetOutputRows).toHaveBeenCalledWith("output-1", 0, 200, undefined, {
        ops: [{ column: "region", op: "eq", value: "east" }],
      });
    });

    it("ANDs an active control selection with an active in-panel filter as separate ops[]/columns entries on the SAME request", async () => {
      jest.useFakeTimers();
      mockGetOutputRows.mockResolvedValue({
        items: [],
        total: 0,
        offset: 0,
        limit: 200,
        materialized: true,
      });
      const store = makeStore();
      const { result } = renderHook(
        () =>
          usePanelSortFilter("panel-1", "dash-1", "output-1", null, [
            { column: "region", op: "eq", value: "east" },
          ]),
        { wrapper: wrapper(store) },
      );

      act(() => {
        result.current.handleFilterChange({ quick: "acme" });
      });
      await act(async () => {
        jest.advanceTimersByTime(300);
        await Promise.resolve();
        await Promise.resolve();
      });

      expect(mockGetOutputRows).toHaveBeenCalledWith("output-1", 0, 200, undefined, {
        quick: "acme",
        ops: [{ column: "region", op: "eq", value: "east" }],
      });
      jest.useRealTimers();
    });

    it("a control change AFTER mount (not just at mount) independently re-triggers the combined-filter fetch, resetting to page 0", async () => {
      mockGetOutputRows.mockResolvedValue({
        items: [],
        total: 0,
        offset: 0,
        limit: 200,
        materialized: true,
      });
      const store = makeStore();
      // Seed pagination at page 1, mirroring the existing "Load more already ran" precedent.
      store.dispatch(
        fetchPanelPage.pending("req-seed", {
          panelId: "panel-1",
          dashboardId: "dash-1",
          outputId: "output-1",
          page: 1,
          pageSize: 50,
        }),
      );
      store.dispatch(
        fetchPanelPage.fulfilled(
          {
            panelId: "panel-1",
            page: 1,
            rows: [{ a: 1 }],
            hasMore: false,
            materialized: true,
            total: 1,
          },
          "req-seed",
          {
            panelId: "panel-1",
            dashboardId: "dash-1",
            outputId: "output-1",
            page: 1,
            pageSize: 50,
          },
        ),
      );

      const output = makeOutput();
      type Ops = NonNullable<Parameters<typeof usePanelSortFilter>[4]>;
      const { rerender } = renderHook(
        ({ ops }: { ops: Ops }) => usePanelSortFilter("panel-1", "dash-1", "output-1", output, ops),
        { wrapper: wrapper(store), initialProps: { ops: [] as Ops } },
      );

      await act(async () => {
        await Promise.resolve();
      });
      mockGetOutputRows.mockClear();

      rerender({ ops: [{ column: "region", op: "eq", value: "west" }] });

      await act(async () => {
        await Promise.resolve();
      });

      expect(mockGetOutputRows).toHaveBeenCalledWith("output-1", 0, 200, undefined, {
        ops: [{ column: "region", op: "eq", value: "west" }],
      });
      expect(store.getState().panels.paginationState["panel-1"].currentPage).toBe(0);
    });
  });
});

// HEL-1191 design.md D9a-ii, C4 — `crossFilterEq` is its own input: never concatenated into
// `controlFilterOps`, but joining the corrective-mount condition and the change key.
describe("usePanelSortFilter — crossFilterEq (HEL-1191 D9a-ii)", () => {
  const EQ = { column: "quarter", value: "Q1" };
  const emptyPage = { items: [], total: 0, offset: 0, limit: 200, materialized: true };

  beforeEach(() => {
    jest.clearAllMocks();
    mockGetOutputRows.mockResolvedValue(emptyPage);
  });

  it("an eq present at mount triggers the one-time corrective fetch, carrying it as a separate ops entry", async () => {
    const store = makeStore();
    renderHook(() => usePanelSortFilter("panel-1", "dash-1", "output-1", makeOutput(), [], EQ), {
      wrapper: wrapper(store),
    });
    await act(async () => {
      await Promise.resolve();
    });

    expect(mockGetOutputRows).toHaveBeenCalledWith("output-1", 0, 200, undefined, {
      ops: [{ column: "quarter", op: "eq", value: "Q1" }],
    });
    expect(store.getState().panels.paginationState["panel-1"].lastQuery).toMatchObject({
      crossFilterEq: EQ,
    });
  });

  it("set, change and clear each re-dispatch page 0 (clear drops the eq)", async () => {
    const store = makeStore();
    type Eq = typeof EQ | null;
    const output = makeOutput();
    const { rerender } = renderHook(
      ({ eq }: { eq: Eq }) => usePanelSortFilter("panel-1", "dash-1", "output-1", output, [], eq),
      { wrapper: wrapper(store), initialProps: { eq: null as Eq } },
    );
    await act(async () => {
      await Promise.resolve();
    });
    mockGetOutputRows.mockClear();

    rerender({ eq: EQ });
    await act(async () => {
      await Promise.resolve();
    });
    expect(mockGetOutputRows).toHaveBeenLastCalledWith("output-1", 0, 200, undefined, {
      ops: [{ column: "quarter", op: "eq", value: "Q1" }],
    });

    rerender({ eq: { column: "quarter", value: "Q2" } });
    await act(async () => {
      await Promise.resolve();
    });
    expect(mockGetOutputRows).toHaveBeenLastCalledWith("output-1", 0, 200, undefined, {
      ops: [{ column: "quarter", op: "eq", value: "Q2" }],
    });

    rerender({ eq: null });
    await act(async () => {
      await Promise.resolve();
    });
    expect(mockGetOutputRows).toHaveBeenLastCalledWith("output-1", 0, 200, undefined, undefined);
    expect(mockGetOutputRows).toHaveBeenCalledTimes(3);
  });

  it("an eq is ANDed with a same-column control op on the SAME request (no override)", async () => {
    const store = makeStore();
    renderHook(
      () =>
        usePanelSortFilter(
          "panel-1",
          "dash-1",
          "output-1",
          makeOutput(),
          [{ column: "quarter", op: "eq", value: "Q2" }],
          EQ,
        ),
      { wrapper: wrapper(store) },
    );
    await act(async () => {
      await Promise.resolve();
    });

    expect(mockGetOutputRows.mock.calls[0][4]?.ops).toEqual([
      { column: "quarter", op: "eq", value: "Q2" },
      { column: "quarter", op: "eq", value: "Q1" },
    ]);
  });
});
