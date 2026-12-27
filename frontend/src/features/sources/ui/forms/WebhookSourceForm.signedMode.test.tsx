// HEL-2271 with HEL-606: the form's two choices together. A signed source is created with its sync mode, the form points an event
// stream at adding rows, and each service says what a repeat of an event does.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import brandsOn from "../../../../../../shared-test-fixtures/connector-brands/brands.json";
import { renderWithStore } from "../../../../test/renderWithStore";
import type { ConnectorBrand } from "../../../connectors/connectorBrands";
import { createWebhookSource } from "../../services/dataSourceServiceWebhook";
import { WebhookSourceForm } from "./WebhookSourceForm";

jest.mock("../../services/dataSourceServiceWebhook", () => ({ createWebhookSource: jest.fn() }));
jest.mock("../../services/dataSourceService", () =>
  require("../../test/AddSourceModalMockFactories").dataSourceServiceMock(),
);

const createMock = jest.mocked(createWebhookSource);
const brand = (brandsOn as ConnectorBrand[]).find((b) => b.id === "webhook") as ConnectorBrand;

function renderForm() {
  renderWithStore(
    <WebhookSourceForm
      brand={brand}
      brands={[brand]}
      name="Events"
      formId="webhook-signed-mode-form"
      onSubmitStart={jest.fn()}
      onNameMissing={jest.fn()}
      onCreated={jest.fn()}
      onClose={jest.fn()}
    />,
  );
}

const choose = (name: string) => fireEvent.click(screen.getByRole("radio", { name }));

beforeEach(() => {
  jest.clearAllMocks();
  createMock.mockResolvedValue({ source: { id: "w1", name: "Events" } } as never);
});

describe.each([
  ["GitHub", "github", "If you redeliver an event from GitHub that was already stored"],
  ["Stripe", "stripe", "If Stripe retries an event that was already stored"],
])("a new %s source", (label, service, repeat) => {
  it("in replace mode points to adding rows, to keep every event", () => {
    renderForm();
    choose(label);
    expect(
      screen.getByText(
        `${label} sends one event in each delivery, so only the newest is kept. To keep every event, choose “Add to the existing rows”.`,
      ),
    ).toBeInTheDocument();
  });

  it("in incremental mode says the cap and what a repeat does, and is created with both", async () => {
    renderForm();
    choose(label);
    choose("Add to the existing rows");
    expect(document.body).toHaveTextContent("Keeps the newest rows, up to 10,000");
    expect(document.body).toHaveTextContent(repeat);
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    await waitFor(() =>
      expect(createMock).toHaveBeenCalledWith("Events", undefined, "incremental", service),
    );
  });
});

it("says nothing about events for your own system", () => {
  renderForm();
  expect(screen.queryByText(/one event in each delivery/)).not.toBeInTheDocument();
});
