// HEL-1861: every share-viewer sender sends the share token in the `X-Share-Token` header (the name is read from the
// seam fixture the backend route spec reads too) and never as a `token` query param.

import fs from "node:fs";
import path from "node:path";

import { httpClient } from "../../../services/httpClient";
import {
  fetchPublicDashboardPanels,
  fetchPublicDistinctValues,
  fetchPublicFilterCapabilities,
  fetchPublicFormSchema,
  fetchPublicOutputMeta,
  fetchPublicPanelRows,
} from "./publicDashboardService";
import { fetchPublicPanelInsight } from "../../panels/insight/insightService";
import { fetchPublicOutputHistory } from "../../panels/history/outputHistoryService";
import { fetchPublicProvenance } from "../../panels/provenance/provenanceService";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn() },
}));
jest.mock("../../panels/ui/renderers/chartPanelModule", () => ({ preloadChartPanel: jest.fn() }));

const HEADER_NAME: string = JSON.parse(
  fs.readFileSync(
    path.resolve(__dirname, "../../../../../shared-test-fixtures/share-token-header/header.json"),
    "utf8",
  ),
).headerName;

const mockedGet = jest.mocked(httpClient.get);

type Sender = [string, (token: string | undefined) => Promise<unknown>];

const senders: Sender[] = [
  ["panels", (t) => fetchPublicDashboardPanels("d1", t as string)],
  ["form-schema", (t) => fetchPublicFormSchema("d1", "p1", t as string)],
  ["rows", (t) => fetchPublicPanelRows("d1", "p1", t)],
  ["output-meta", (t) => fetchPublicOutputMeta("d1", "p1", t)],
  ["filter-capabilities", (t) => fetchPublicFilterCapabilities("d1", "p1", t)],
  ["distinct-values", (t) => fetchPublicDistinctValues("d1", "p1", t, "col")],
  ["insight", (t) => fetchPublicPanelInsight("d1", "p1", t)],
  ["history", (t) => fetchPublicOutputHistory("d1", "p1", t)],
  ["provenance", (t) => fetchPublicProvenance("d1", "p1", t)],
];

interface Config {
  headers?: Record<string, string>;
  params?: Record<string, unknown>;
}

describe.each(senders)("share-viewer sender %s", (_name, send) => {
  beforeEach(() => {
    mockedGet.mockReset();
    mockedGet.mockResolvedValue({ data: { items: [], fields: [], schema: [], render: null } });
  });

  it("sends the token in the share-token header and never in params", async () => {
    await send("test-token-value");
    const config = (mockedGet.mock.calls[0][1] ?? {}) as Config;
    expect(config.headers?.[HEADER_NAME]).toBe("test-token-value");
    expect(config.params ?? {}).not.toHaveProperty("token");
  });

  it("adds no headers key and no token param without a token", async () => {
    // `panels` and `form-schema` always take a token; the rest accept a signed-in grantee with none.
    if (_name === "panels" || _name === "form-schema") return;
    await send(undefined);
    const config = (mockedGet.mock.calls[0][1] ?? {}) as Config;
    expect(config).not.toHaveProperty("headers");
    expect(config.params ?? {}).not.toHaveProperty("token");
  });
});
