import announceFixture from "../../../../../shared-test-fixtures/alert-inbox/announce.json";
import listFixture from "../../../../../shared-test-fixtures/alert-inbox/list.json";
import statusFixture from "../../../../../shared-test-fixtures/alert-inbox/status.json";
import { httpClient } from "../../../services/httpClient";
import { alertValueText } from "../ui/AlertRow";
import type { AlertInboxList } from "../types/alert";
import {
  announceAlerts,
  dismissAlert,
  fetchAlerts,
  fetchAlertStatus,
  markAlertRead,
  markAllAlertsRead,
} from "./alertsService";

// The seam: the backend's AlertInboxRoutesSpec reads the same fixtures and checks its routes answer with these shapes.
describe("alertsService against the shared wire fixtures", () => {
  let get: jest.SpyInstance;
  let post: jest.SpyInstance;

  beforeEach(() => {
    get = jest.spyOn(httpClient, "get");
    post = jest.spyOn(httpClient, "post");
  });
  afterEach(() => jest.restoreAllMocks());

  it("reads the status, sending `since` back exactly as received", async () => {
    get.mockResolvedValue({ data: statusFixture });
    const first = await fetchAlertStatus(null);
    expect(first).toEqual({ unread: 2, unannounced: 1, asOf: "2027-01-01T10:00:00.123456Z" });
    await fetchAlertStatus(first.asOf);
    expect(get.mock.calls).toEqual([
      ["/api/alert-inbox/status", { params: undefined }],
      ["/api/alert-inbox/status", { params: { since: "2027-01-01T10:00:00.123456Z" } }],
    ]);
  });

  it("reads the list and passes the cursor back unchanged", async () => {
    get.mockResolvedValue({ data: listFixture });
    const page = (await fetchAlerts(null)) as AlertInboxList;
    expect(page.items.map((item) => [item.ruleName, alertValueText(item.value)])).toEqual([
      ["Daily orders dropped", "Value 42"],
      ["Latency up", "Value 120, compared with 100"],
    ]);
    expect(page.items[0].output?.pipelineId).toBe("pipeline-1");
    await fetchAlerts(page.nextCursor ?? null);
    expect(get.mock.calls[1]).toEqual([
      "/api/alert-inbox",
      { params: { before: page.nextCursor } },
    ]);
  });

  it("posts the actions to the inbox routes", async () => {
    post.mockResolvedValue({ data: announceFixture });
    await expect(announceAlerts("t1")).resolves.toEqual({
      count: 1,
      severity: "warning",
      ruleName: "Latency up",
    });
    await markAlertRead("e1");
    await dismissAlert("e1");
    await markAllAlertsRead("t2");
    expect(post.mock.calls).toEqual([
      ["/api/alert-inbox/announce", { since: "t1" }],
      ["/api/alert-inbox/e1/read"],
      ["/api/alert-inbox/e1/dismiss"],
      ["/api/alert-inbox/read-all", { upTo: "t2" }],
    ]);
  });
});
