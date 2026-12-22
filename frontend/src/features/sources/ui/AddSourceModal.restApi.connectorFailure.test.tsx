// HEL-2213: a failed connector list in the Add source modal's REST form. Retry reloads the list without touching what was typed.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import { fetchConnectors as fetchConnectorsRequest } from "../../connectors/services/connectorEntityService";
import { renderWithStore } from "../../../test/renderWithStore";
import { AddSourceModal } from "./AddSourceModal";

jest.mock("../../connectors/services/connectorEntityService", () =>
  require("../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../services/connectorService", () =>
  require("../test/AddSourceModalMockFactories").connectorServiceMock(),
);
jest.mock("../services/dataSourceService", () =>
  require("../test/AddSourceModalMockFactories").dataSourceServiceMock(),
);

const fetchConnectorsMock = jest.mocked(fetchConnectorsRequest);

const REST_CONNECTOR = {
  id: "connector-1",
  ownerId: "user-1",
  name: "Test API",
  kind: "rest_api",
  baseUrl: "https://api.example.com",
  config: { authType: "none" },
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
} as const;

describe("AddSourceModal REST form, connector list failure (HEL-2213)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
      this.dispatchEvent(new Event("close"));
    });
  });

  it("keeps every typed field when the list fails to load and Retry loads it", async () => {
    fetchConnectorsMock.mockReset();
    fetchConnectorsMock.mockRejectedValueOnce(new Error("down"));
    fetchConnectorsMock.mockResolvedValue([REST_CONNECTOR]);
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);

    const retry = await screen.findByRole("button", { name: "Retry" });
    expect(screen.queryByText(/No REST Connector yet/)).toBeNull();

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Sales API" } });
    fireEvent.change(screen.getByLabelText("JSON path"), { target: { value: "data.items" } });
    // Query params is the first key/value list in the form (Headers is the second).
    fireEvent.click(screen.getAllByRole("button", { name: "Add row" })[0]);
    fireEvent.change(screen.getByLabelText("Query params name"), { target: { value: "limit" } });
    fireEvent.change(screen.getByLabelText("Query params value"), { target: { value: "50" } });

    fireEvent.click(retry);
    await screen.findByRole("combobox", { name: "Connector" });
    await waitFor(() => expect(fetchConnectorsMock).toHaveBeenCalledTimes(2));

    expect(screen.getByLabelText("Source name")).toHaveValue("Sales API");
    expect(screen.getByLabelText("JSON path")).toHaveValue("data.items");
    expect(screen.getByLabelText("Query params name")).toHaveValue("limit");
    expect(screen.getByLabelText("Query params value")).toHaveValue("50");
  });
});
