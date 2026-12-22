// HEL-2213: a failed connector list in the REST form shows the failure with a Retry, never "No REST Connector yet" (which says
// the list loaded and is empty). Replaces HEL-514's guard that pinned the old output.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../../test/renderWithStore";
import { fetchConnectors } from "../../../connectors/services/connectorEntityService";
import { useRestSourceForm } from "../../hooks/useRestSourceForm";
import { RestApiForm } from "./RestApiForm";

jest.mock("../../../connectors/services/connectorEntityService", () =>
  require("../../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);

const fetchConnectorsMock = jest.mocked(fetchConnectors);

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

function Harness() {
  const form = useRestSourceForm();
  return <RestApiForm form={form} />;
}

beforeEach(() => {
  fetchConnectorsMock.mockReset();
});

it("a failed connector list shows the failure and a Retry, not the empty state or a create offer", async () => {
  fetchConnectorsMock.mockRejectedValue(new Error("down"));
  renderWithStore(<Harness />);
  expect(await screen.findByText("Your connectors could not be loaded.")).toBeInTheDocument();
  expect(screen.getByRole("button", { name: "Retry" })).toBeEnabled();
  expect(screen.queryByText(/No REST Connector yet/)).toBeNull();
  expect(screen.queryByText("+ Create new Connector")).toBeNull();
  expect(screen.queryByRole("combobox", { name: "Connector" })).toBeNull();
});

it("Retry asks for the list again and shows the picker with the loaded connector", async () => {
  fetchConnectorsMock.mockRejectedValueOnce(new Error("down"));
  fetchConnectorsMock.mockResolvedValue([REST_CONNECTOR]);
  renderWithStore(<Harness />);
  fireEvent.click(await screen.findByRole("button", { name: "Retry" }));
  const picker = await screen.findByRole("combobox", { name: "Connector" });
  expect(fetchConnectorsMock).toHaveBeenCalledTimes(2);
  fireEvent.click(picker);
  expect(await screen.findByRole("option", { name: /Test API/ })).toBeInTheDocument();
  expect(screen.queryByText("Your connectors could not be loaded.")).toBeNull();
});

it("Retry failing again keeps the failure and an enabled Retry", async () => {
  fetchConnectorsMock.mockRejectedValue(new Error("down"));
  renderWithStore(<Harness />);
  fireEvent.click(await screen.findByRole("button", { name: "Retry" }));
  await waitFor(() => expect(fetchConnectorsMock).toHaveBeenCalledTimes(2));
  await waitFor(() => expect(screen.getByRole("button", { name: "Retry" })).toBeEnabled());
  expect(screen.getByText("Your connectors could not be loaded.")).toBeInTheDocument();
  expect(screen.queryByText(/No REST Connector yet/)).toBeNull();
});

it("a list that loaded and is empty still shows the empty state, without the failure", async () => {
  fetchConnectorsMock.mockResolvedValue([]);
  renderWithStore(<Harness />);
  expect(await screen.findByText(/No REST Connector yet/)).toBeInTheDocument();
  expect(screen.queryByText("Your connectors could not be loaded.")).toBeNull();
  expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
});
