// HEL-1783 D3b + skeptic-design-6 CR1-CR3: a card mounting on a shared dashboard's WARM-RESTORED window (a per-panel-scoped
// Output has no run baseline and, after a reload, no metadata at mount) reuses that window, and makes ZERO rows requests across
// its whole first mount -- before and after the scoped metadata resolves -- for a persisted default sort, a persisted column
// filter and a URL control filter. The host below mirrors `PanelCard` + `PanelCardBody`: the same three hooks wired the same way.
import { act, waitFor } from "@testing-library/react";
import {
  fetchPublicOutputMeta,
  fetchPublicPanelRows,
} from "../../dashboards/services/publicDashboardService";
import { clearWarmState, setWarmStoreForTests } from "../../dashboards/tabs/warm/warmCache";
import { MemoryWarmStore } from "../../dashboards/tabs/warm/warmStore";
import {
  getOutputById,
  getOutputRows,
  type OutputRowsFilter,
  type OutputRowsFilterOp,
} from "../../pipelines/services/outputService";
import { invalidateOutput, release, resetOutputFreshness, retain } from "../state/outputFreshness";
import { scopeOutputToPanel, unscopeOutput } from "../state/outputMetaCache";
import { isReusable } from "../state/panelRowsReuse";
import { clearRestoreMarkers, hasRestoreMarker, markRestored } from "../state/restoreMarkers";
import { resetRunBaselines } from "../services/pipelineRunFanout";
import type { PanelLastQuery } from "../types/panel";
import { settledWindow } from "../../../test/warmFixtures";
import {
  CAPTURED,
  restoreViaStoredCopy,
  mount,
  settle,
} from "../test/usePanelDataRestoreMarkerHelpers";

jest.mock("../../dashboards/services/publicDashboardService");

jest.mock("../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../pipelines/services/outputService"),
  getOutputRows: jest.fn(),
  getOutputById: jest.fn(),
}));

jest.mock("../../toasts/hooks/useToast", () => ({ useToast: () => ({ push: jest.fn() }) }));

jest.mock("../services/panelService", () => ({ fetchPanels: jest.fn() }));

jest.mock("../../dashboards/tabs/dashboardChangesService", () => ({
  fetchDashboardChanges: jest.fn(),
}));

jest.mock("../../auth/services/authService", () => ({
  patchDashboardTabsRequest: jest.fn().mockResolvedValue(undefined),
}));

const publicRows = jest.mocked(fetchPublicPanelRows);

const publicMeta = jest.mocked(fetchPublicOutputMeta);

const outputRows = jest.mocked(getOutputRows);

const outputById = jest.mocked(getOutputById);

const OPS: OutputRowsFilterOp[] = [{ column: "team", op: "eq", value: "red" }];

interface Variant {
  name: string;
  lastQuery: PanelLastQuery;
  config: Record<string, unknown>;
  ops: OutputRowsFilterOp[];
}

const sortAsc = { column: "team", direction: "asc" as const };

const colFilter: OutputRowsFilter = { columns: { team: "red" } };

const VARIANTS: Variant[] = [
  {
    name: "a persisted default columnSort",
    lastQuery: { outputId: "o1", sort: sortAsc, crossFilterEq: null },
    config: { columnSort: { key: "team", direction: "asc" } },
    ops: [],
  },
  {
    name: "persisted columnFilters",
    lastQuery: { outputId: "o1", filter: colFilter, crossFilterEq: null },
    config: { columnFilters: { columns: { team: "red" } } },
    ops: [],
  },
  {
    name: "a URL control filter",
    lastQuery: { outputId: "o1", filter: { ops: OPS }, crossFilterEq: null },
    config: {},
    ops: OPS,
  },
];

let resolveMeta: (config: Record<string, unknown>) => void = () => undefined;

beforeEach(async () => {
  await clearWarmState();
  resetOutputFreshness();
  resetRunBaselines();
  clearRestoreMarkers();
  unscopeOutput("o1");
  setWarmStoreForTests(new MemoryWarmStore());
  publicRows.mockReset();
  outputRows.mockReset();
  outputById.mockReset();
  publicRows.mockResolvedValue({ items: [{ team: "red" }], total: 1, columns: ["team"] } as never);
  publicMeta.mockReset();
  publicMeta.mockImplementation(
    () =>
      new Promise((resolve) => {
        resolveMeta = (config) => resolve({ kind: "table", config, schema: [], ownerId: null });
      }),
  );
});

afterEach(() => {
  // Neither Output route (rows or metadata) is ever reached from a shared dashboard's restored panel.
  expect(outputRows).not.toHaveBeenCalled();
  expect(outputById).not.toHaveBeenCalled();
});

describe("a shared panel restored from a stored copy: ZERO rows requests across the whole first mount (CR2)", () => {
  it.each(VARIANTS)("$name", async ({ lastQuery, config, ops }) => {
    const harness = await restoreViaStoredCopy(lastQuery);
    mount(harness, ops);
    expect(hasRestoreMarker("pa1")).toBe(true);
    await settle();
    expect(hasRestoreMarker("pa1")).toBe(true);
    expect(publicRows).not.toHaveBeenCalled(); // before the scoped metadata resolves
    await act(async () => resolveMeta(config));
    await settle();
    expect(publicMeta).toHaveBeenCalledWith("a", "pa1");
    expect(publicRows).not.toHaveBeenCalled(); // after it resolves
    expect(harness.getState().panels.paginationState.pa1.rows).toEqual([{ a: 1 }]);
  });

  it.each(VARIANTS)("$name, under StrictMode", async ({ lastQuery, config, ops }) => {
    const harness = await restoreViaStoredCopy(lastQuery);
    mount(harness, ops, true);
    await settle();
    expect(publicRows).not.toHaveBeenCalled();
    await act(async () => resolveMeta(config));
    await settle();
    expect(publicRows).not.toHaveBeenCalled();
    expect(hasRestoreMarker("pa1")).toBe(true); // StrictMode's simulated unmount consumed nothing
  });

  it("a persisted default that DIFFERS from the captured window's query makes exactly one per-panel rows request", async () => {
    const harness = await restoreViaStoredCopy({
      outputId: "o1",
      sort: sortAsc,
      crossFilterEq: null,
    });
    mount(harness);
    await settle();
    expect(publicRows).not.toHaveBeenCalled();
    await act(async () => resolveMeta({ columnSort: { key: "team", direction: "desc" } }));
    await waitFor(() => expect(publicRows).toHaveBeenCalledTimes(1));
    await settle();
    expect(publicRows).toHaveBeenCalledTimes(1);
    expect(publicRows.mock.calls[0][5]).toEqual({ column: "team", direction: "desc" });
  });

  it("a stale window (its Output's generation moved before the mount) is re-read, marker or not", async () => {
    const harness = await restoreViaStoredCopy({ outputId: "o1", crossFilterEq: null });
    invalidateOutput("o1");
    mount(harness);
    await waitFor(() => expect(publicRows).toHaveBeenCalledTimes(1));
  });
});

describe("marker lifetime: gone for any later mount (D3b)", () => {
  it("after the first mount reused the window and unmounted, a later mount re-reads (data may have advanced unseen)", async () => {
    const harness = await restoreViaStoredCopy({ outputId: "o1", crossFilterEq: null });
    const first = mount(harness);
    await settle();
    await act(async () => resolveMeta({}));
    expect(publicRows).not.toHaveBeenCalled();
    first.unmount();
    await settle();
    expect(hasRestoreMarker("pa1")).toBe(false);
    mount(harness);
    await waitFor(() => expect(publicRows).toHaveBeenCalledTimes(1));
  });

  it("a restored card whose FIRST mount fetched (its Output's data moved) and is remounted re-reads too", async () => {
    const harness = await restoreViaStoredCopy({ outputId: "o1", crossFilterEq: null });
    invalidateOutput("o1"); // the restored window is stale: the first mount must fetch
    const first = mount(harness);
    await waitFor(() => expect(publicRows).toHaveBeenCalledTimes(1));
    await settle();
    expect(hasRestoreMarker("pa1")).toBe(false);
    first.unmount();
    await settle();
    // Same query, current generation, retained: only a surviving marker could make this mount reuse (and serve stale rows).
    retain("o1");
    mount(harness);
    await waitFor(() => expect(publicRows).toHaveBeenCalledTimes(2));
  });
});

describe("isReusable for a per-panel-scoped Output (D3b)", () => {
  const entry = { ...settledWindow("o1", CAPTURED), generation: 0 };
  const query = { outputId: "o1", crossFilterEq: null };

  beforeEach(() => {
    resetOutputFreshness();
  });

  function retained() {
    // retained for the test's duration
    jest.requireActual("../state/outputFreshness").retain("o1");
  }

  it("needs the restore marker: without it a scoped Output (no metadata, no run baseline) is never reusable", () => {
    scopeOutputToPanel("o1", "a", "pa1");
    retained();
    expect(isReusable(entry, query, "pa1")).toBe(false);
    markRestored("a", ["pa1"]);
    expect(isReusable(entry, query, "pa1")).toBe(true);
    release("o1");
  });

  it("with the marker still requires a settled OK window, the same query, retention and generation", () => {
    scopeOutputToPanel("o1", "a", "pa1");
    retained();
    markRestored("a", ["pa1"]);
    expect(isReusable({ ...entry, isLoadingMore: true }, query, "pa1")).toBe(false);
    expect(isReusable({ ...entry, lastFetchOk: false }, query, "pa1")).toBe(false);
    expect(isReusable(entry, { ...query, sort: sortAsc }, "pa1")).toBe(false);
    expect(isReusable({ ...entry, generation: 7 }, query, "pa1")).toBe(false);
    release("o1");
  });

  it("an UNSCOPED (owner) Output with no run baseline is never reusable, marker or not", () => {
    retained();
    markRestored("a", ["pa1"]);
    expect(isReusable(entry, query, "pa1")).toBe(false);
    release("o1");
  });
});
