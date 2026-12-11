import { httpClient } from "../../../services/httpClient";
import { fetchAuditEvents } from "./auditEventService";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn() },
}));

const getMock = jest.mocked(httpClient.get);

beforeEach(() => {
  getMock.mockReset();
  getMock.mockResolvedValue({ data: { items: [], total: 0, offset: 0, limit: 50 } });
});

describe("fetchAuditEvents (HEL-2047)", () => {
  it("sends sort and direction as query params alongside offset and limit", async () => {
    await fetchAuditEvents({}, 50, 50, { key: "action", direction: "asc" });
    expect(getMock).toHaveBeenCalledWith("/api/audit-events", {
      params: { offset: 50, limit: 50, sort: "action", direction: "asc" },
    });
  });

  it("sends neither sort param when no sort is given (the server default applies)", async () => {
    await fetchAuditEvents({}, 0, 50);
    expect(getMock).toHaveBeenCalledWith("/api/audit-events", { params: { offset: 0, limit: 50 } });
  });
});
