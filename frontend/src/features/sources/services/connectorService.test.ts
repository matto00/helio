import { httpClient } from "../../../services/httpClient";
import * as connectorService from "./connectorService";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn() },
}));

describe("connectorService (HEL-2181)", () => {
  it("lists brands from GET /api/connector-brands", async () => {
    jest.mocked(httpClient.get).mockResolvedValue({ data: [{ id: "rest_api" }] });
    await expect(connectorService.listConnectorBrands()).resolves.toEqual([{ id: "rest_api" }]);
    expect(httpClient.get).toHaveBeenCalledWith("/api/connector-brands");
  });

  it("no longer exposes the connector-types reader the picker used", () => {
    expect("listConnectors" in connectorService).toBe(false);
  });
});
