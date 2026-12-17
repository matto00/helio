// HEL-2171 D2: the panel-list read sends an explicit page limit equal to the server's current default, so the list the
// grid shows is unchanged and a read is "complete" exactly when it returns fewer panels than that limit.
import { httpClient } from "../../../services/httpClient";
import { fetchPanels } from "./panelService";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn() },
}));
const get = jest.mocked(httpClient.get);

describe("fetchPanels", () => {
  it("pins the page limit to 200 and still returns the items", async () => {
    get.mockResolvedValue({ data: { items: [{ id: "p1" }], total: 1 } });
    const panels = await fetchPanels("d1");
    expect(get).toHaveBeenCalledWith("/api/dashboards/d1/panels", { params: { limit: 200 } });
    expect(panels).toEqual([{ id: "p1" }]);
  });
});
