// HEL-606: the sync mode choice of the Incoming webhook form. `replace` is chosen and is not sent.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import brandsOn from "../../../../../../shared-test-fixtures/connector-brands/brands.json";
import { renderWithStore } from "../../../../test/renderWithStore";
import type { ConnectorBrand } from "../../../connectors/connectorBrands";
import { createWebhookSource } from "../../services/dataSourceServiceWebhook";
import { WebhookSourceForm } from "./WebhookSourceForm";

jest.mock("../../services/dataSourceServiceWebhook", () => ({ createWebhookSource: jest.fn() }));
jest.mock("../../services/dataSourceService", () => ({
  fetchSources: jest.fn(() => Promise.resolve([])),
}));

const createMock = jest.mocked(createWebhookSource);
const brand = (brandsOn as ConnectorBrand[]).find((b) => b.id === "webhook") as ConnectorBrand;

function renderForm() {
  renderWithStore(
    <WebhookSourceForm
      brand={brand}
      brands={[brand]}
      name="Orders"
      formId="webhook-mode-form"
      onSubmitStart={jest.fn()}
      onNameMissing={jest.fn()}
      onCreated={jest.fn()}
      onClose={jest.fn()}
    />,
  );
}

const radio = (name: string) => screen.getByRole("radio", { name });

beforeEach(() => {
  jest.clearAllMocks();
  createMock.mockResolvedValue({ source: { id: "w1", name: "Orders" } } as never);
});

describe("the sync mode of a new webhook source", () => {
  it("offers both modes with replace chosen, and says nothing about a cap", () => {
    renderForm();
    expect(radio("Replace all rows")).toHaveAttribute("aria-checked", "true");
    expect(radio("Add to the existing rows")).toHaveAttribute("aria-checked", "false");
    expect(screen.queryByText(/added twice/)).not.toBeInTheDocument();
  });

  it("for adding says the cap, that the oldest go, and that a repeated delivery adds twice", () => {
    renderForm();
    fireEvent.click(radio("Add to the existing rows"));
    expect(
      screen.getByText(
        "Keeps the newest rows, up to 10,000; fewer when the rows are large. If a sender repeats a delivery, for example after a timeout, its rows are added twice.",
      ),
    ).toBeInTheDocument();
  });

  it("sends incremental when chosen", async () => {
    renderForm();
    fireEvent.click(radio("Add to the existing rows"));
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    await waitFor(() =>
      expect(createMock).toHaveBeenCalledWith("Orders", undefined, "incremental"),
    );
  });
});
