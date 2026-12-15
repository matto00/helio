import { httpClient } from "../../../services/httpClient";
import { askPanel } from "../../ask/services/askService";
import { fetchPublicOutputHistory } from "../../panels/history/outputHistoryService";
import { fetchPublicPanelInsight } from "../../panels/insight/insightService";
import { fetchPublicProvenance } from "../../panels/provenance/provenanceService";
import { fetchPanels } from "../../panels/services/panelService";
import { fetchDashboardPanelStatus } from "../../panels/services/panelStatusService";
import {
  deleteDashboard,
  duplicateDashboard,
  exportDashboard,
  renameDashboard,
  repairDashboardLayout,
  updateDashboardAppearance,
  updateDashboardLayout,
} from "./dashboardService";
import { moveDashboardToFolder } from "./dashboardFolderService";
import {
  fetchPublicDashboardPanels,
  fetchPublicDistinctValues,
  fetchPublicFilterCapabilities,
  fetchPublicFormSchema,
  fetchPublicOutputMeta,
  fetchPublicPanelRows,
} from "./publicDashboardService";
import { createShareToken, listShareTokens, revokeShareToken } from "./shareTokenService";
import { defaultDashboardAppearance } from "../../../theme/appearance";

// HEL-2135: every dashboard-scoped service function refuses a missing dashboard id (undefined, null, "", "undefined",
// "null") by rejecting, and sends no request. A real id still reaches the same path as before the guard. The original
// sighting of `/api/dashboards/undefined/panels` was never reproduced; this proves only that it cannot leave through these.

jest.mock("../../../services/httpClient", () => ({
  httpClient: {
    get: jest.fn(),
    post: jest.fn(),
    put: jest.fn(),
    patch: jest.fn(),
    delete: jest.fn(),
    request: jest.fn(),
  },
}));

const METHODS = ["get", "post", "put", "patch", "delete", "request"] as const;
const mocks = METHODS.map((m) => jest.mocked(httpClient[m]));

const MISSING: Array<[string, unknown]> = [
  ["undefined", undefined],
  ["null", null],
  ["an empty string", ""],
  ['the string "undefined"', "undefined"],
  ['the string "null"', "null"],
];

interface Site {
  name: string;
  method: (typeof METHODS)[number];
  path: string;
  call: (id: string) => Promise<unknown>;
}

const SITES: Site[] = [
  {
    name: "fetchPanels",
    method: "get",
    path: "/api/dashboards/D/panels",
    call: (id) => fetchPanels(id),
  },
  {
    name: "fetchDashboardPanelStatus",
    method: "get",
    path: "/api/dashboards/D/panel-status",
    call: (id) => fetchDashboardPanelStatus(id),
  },
  {
    name: "fetchPublicOutputHistory",
    method: "get",
    path: "/api/dashboards/D/panels/p1/history",
    call: (id) => fetchPublicOutputHistory(id, "p1"),
  },
  {
    name: "fetchPublicPanelInsight",
    method: "get",
    path: "/api/dashboards/D/panels/p1/insight",
    call: (id) => fetchPublicPanelInsight(id, "p1"),
  },
  {
    name: "fetchPublicProvenance",
    method: "get",
    path: "/api/dashboards/D/panels/p1/provenance",
    call: (id) => fetchPublicProvenance(id, "p1"),
  },
  {
    name: "askPanel",
    method: "post",
    path: "/api/dashboards/D/panels/p1/ask",
    call: (id) => askPanel(id, "p1", "why?"),
  },
  {
    name: "fetchPublicDashboardPanels",
    method: "get",
    path: "/api/dashboards/D/panels",
    call: (id) => fetchPublicDashboardPanels(id, "tok"),
  },
  {
    name: "fetchPublicFormSchema",
    method: "get",
    path: "/api/dashboards/D/panels/p1/form-schema",
    call: (id) => fetchPublicFormSchema(id, "p1", "tok"),
  },
  {
    name: "fetchPublicPanelRows",
    method: "get",
    path: "/api/dashboards/D/panels/p1/rows",
    call: (id) => fetchPublicPanelRows(id, "p1", "tok"),
  },
  {
    name: "fetchPublicOutputMeta",
    method: "get",
    path: "/api/dashboards/D/panels/p1/output-meta",
    call: (id) => fetchPublicOutputMeta(id, "p1", "tok"),
  },
  {
    name: "fetchPublicFilterCapabilities",
    method: "get",
    path: "/api/dashboards/D/panels/p1/filter-capabilities",
    call: (id) => fetchPublicFilterCapabilities(id, "p1", "tok"),
  },
  {
    name: "fetchPublicDistinctValues",
    method: "get",
    path: "/api/dashboards/D/panels/p1/distinct-values",
    call: (id) => fetchPublicDistinctValues(id, "p1", "tok", "region"),
  },
  {
    name: "listShareTokens",
    method: "get",
    path: "/api/dashboards/D/share-tokens",
    call: (id) => listShareTokens(id),
  },
  {
    name: "createShareToken",
    method: "post",
    path: "/api/dashboards/D/share-tokens",
    call: (id) => createShareToken(id, {}),
  },
  {
    name: "revokeShareToken",
    method: "delete",
    path: "/api/dashboards/D/share-tokens/t1",
    call: (id) => revokeShareToken(id, "t1"),
  },
  {
    name: "moveDashboardToFolder",
    method: "put",
    path: "/api/dashboards/D/folder",
    call: (id) => moveDashboardToFolder(id, null),
  },
  {
    name: "renameDashboard",
    method: "patch",
    path: "/api/dashboards/D",
    call: (id) => renameDashboard(id, "n"),
  },
  {
    name: "updateDashboardAppearance",
    method: "patch",
    path: "/api/dashboards/D",
    call: (id) => updateDashboardAppearance(id, defaultDashboardAppearance),
  },
  {
    name: "deleteDashboard",
    method: "delete",
    path: "/api/dashboards/D",
    call: (id) => deleteDashboard(id),
  },
  {
    name: "updateDashboardLayout",
    method: "patch",
    path: "/api/dashboards/D/update",
    call: (id) => updateDashboardLayout(id, {}),
  },
  {
    name: "repairDashboardLayout",
    method: "post",
    path: "/api/dashboards/D/layout/repair",
    call: (id) => repairDashboardLayout(id, {}),
  },
  {
    name: "duplicateDashboard",
    method: "post",
    path: "/api/dashboards/D/duplicate",
    call: (id) => duplicateDashboard(id),
  },
  {
    name: "exportDashboard",
    method: "get",
    path: "/api/dashboards/D/export",
    call: (id) => exportDashboard(id, "name"),
  },
];

beforeEach(() => {
  for (const mock of mocks) {
    mock.mockReset();
    // A request that does go out resolves with an empty body, so a missing guard shows as "did not reject" and "was called".
    mock.mockResolvedValue({ data: { items: [], render: null, fields: [], values: [] } } as never);
  }
});

const sentRequests = () => mocks.reduce((n, mock) => n + mock.mock.calls.length, 0);

describe.each(SITES)("$name", (site) => {
  it.each(MISSING)(
    "rejects naming the missing id and sends nothing for %s",
    async (_label, value) => {
      await expect(site.call(value as string)).rejects.toThrow(/missing dashboard id/i);
      expect(sentRequests()).toBe(0);
    },
  );

  it("still sends the same path for a real id", async () => {
    URL.createObjectURL = jest.fn(() => "blob:x");
    URL.revokeObjectURL = jest.fn();
    await site.call("D").catch(() => undefined);
    const mock = jest.mocked(httpClient[site.method]);
    expect(mock).toHaveBeenCalledTimes(1);
    expect(mock.mock.calls[0][0]).toBe(site.path);
  });
});
