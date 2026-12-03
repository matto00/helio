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
  isFilterActive,
} from "../../pipelines/services/outputService";
import { resetOutputFreshness, retain } from "../state/outputFreshness";
import { fetchOutputMeta, unscopeOutput } from "../state/outputMetaCache";
import { clearRestoreMarkers } from "../state/restoreMarkers";
import { resetRunBaselines } from "../services/pipelineRunFanout";
import type { PanelLastQuery } from "../types/panel";
import { restoreViaStoredCopy, mount, settle } from "../test/usePanelDataRestoreMarkerHelpers";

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

// Final-gate CR1: after a marker reuse, the rows on screen must correspond to the query the card shows. The card's own
// `activeSort`/`activeFilter` are reseeded from the Output's persisted defaults on every mount, so a window captured under an
// interactive sort/filter (or a default removed since) must be corrected when the card has no terms.
describe("a marker reuse never leaves rows that disagree with the card's query (final-gate CR1)", () => {
  const SERVER_VARIANTS: Array<[string, PanelLastQuery]> = [
    [
      "an interactive column filter on a CONTROL column",
      { outputId: "o1", filter: { columns: { team: "red" } }, crossFilterEq: null },
    ],
    [
      "an interactive sort on a CONTROL column",
      { outputId: "o1", sort: { column: "team", direction: "asc" }, crossFilterEq: null },
    ],
    [
      "a persisted default sort that was REMOVED after the capture",
      { outputId: "o1", sort: { column: "team", direction: "desc" }, crossFilterEq: null },
    ],
  ];

  it.each(SERVER_VARIANTS)(
    "(i) %s: exactly one per-panel rows request, and the window ends unsorted and unfiltered",
    async (_name, lastQuery) => {
      const harness = await restoreViaStoredCopy(lastQuery);
      mount(harness);
      await settle();
      await act(async () => resolveMeta({}));
      await waitFor(() => expect(publicRows).toHaveBeenCalledTimes(1));
      await settle();
      expect(publicRows).toHaveBeenCalledTimes(1);
      const after = harness.getState().panels.paginationState.pa1.lastQuery;
      expect(after?.sort).toBeUndefined();
      expect(isFilterActive(after?.filter)).toBe(false);
    },
  );

  it.each([
    [
      "a sort on a NON-control column",
      {
        outputId: "o1",
        sort: { column: "revenue", direction: "asc" as const },
        crossFilterEq: null,
      },
    ],
    [
      "a column filter on a NON-control column",
      { outputId: "o1", filter: { columns: { revenue: "9" } }, crossFilterEq: null },
    ],
  ] as Array<[string, PanelLastQuery]>)(
    "(ii) %s: no rows request (client-only), and the recorded query is the card's",
    async (_name, lastQuery) => {
      const harness = await restoreViaStoredCopy(lastQuery);
      mount(harness);
      await settle();
      await act(async () => resolveMeta({}));
      await settle();
      expect(publicRows).not.toHaveBeenCalled();
      const after = harness.getState().panels.paginationState.pa1.lastQuery;
      expect(after?.sort).toBeUndefined();
      expect(isFilterActive(after?.filter)).toBe(false);
    },
  );

  it.each(SERVER_VARIANTS)(
    "(iii) memory path, metadata held at mount, %s: exactly one request",
    async (_name, lastQuery) => {
      const harness = await restoreViaStoredCopy(lastQuery);
      const held = fetchOutputMeta("o1"); // the scoped read a previous card of this Output left behind
      resolveMeta({});
      await held;
      retain("o1");
      mount(harness);
      await waitFor(() => expect(publicRows).toHaveBeenCalledTimes(1));
      await settle();
      expect(publicRows).toHaveBeenCalledTimes(1);
      const after = harness.getState().panels.paginationState.pa1.lastQuery;
      expect(after?.sort).toBeUndefined();
      expect(isFilterActive(after?.filter)).toBe(false);
    },
  );
});
