// HEL-609 D12: the row key and the skip setting of a new webhook source that adds rows.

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
      formId="webhook-dedupe-form"
      onSubmitStart={jest.fn()}
      onNameMissing={jest.fn()}
      onCreated={jest.fn()}
      onClose={jest.fn()}
    />,
  );
}

const radio = (name: string) => screen.getByRole("radio", { name });
const keys = () => screen.getByRole("textbox", { name: /Key columns/ });
const skip = () => screen.getByRole("switch", { name: "Skip repeated deliveries" });
const create = () => fireEvent.click(screen.getByRole("button", { name: "Create source" }));
const form = () => document.getElementById("webhook-dedupe-form") as HTMLElement;

function adding() {
  renderForm();
  fireEvent.click(radio("Add to the existing rows"));
}

beforeEach(() => {
  jest.clearAllMocks();
  createMock.mockResolvedValue({ source: { id: "w1", name: "Orders" } } as never);
});

describe("the duplicate settings of a new webhook source", () => {
  it("are offered only while rows are added, with no key and the setting off", () => {
    renderForm();
    expect(screen.queryByRole("textbox", { name: /Key columns/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("switch")).not.toBeInTheDocument();
    fireEvent.click(radio("Add to the existing rows"));
    expect(keys()).toHaveValue("");
    expect(skip()).not.toBeChecked();
    expect(screen.queryByRole("radio", { name: "Keep the newest row" })).not.toBeInTheDocument();
    expect(form()).toHaveTextContent("its rows are added twice.");
  });

  it("offer which row to keep once a name is entered, the newest chosen, and say what follows", () => {
    adding();
    fireEvent.change(keys(), { target: { value: "id" } });
    expect(radio("Keep the newest row")).toHaveAttribute("aria-checked", "true");
    expect(form()).toHaveTextContent("turn on Skip repeated deliveries");
    expect(form()).toHaveTextContent("The newest row is the last to arrive");
    fireEvent.click(radio("Keep the first row"));
    expect(form()).toHaveTextContent("its rows are left out if their keys are still stored.");
  });

  it("send the names, one per line, trimmed and without empty lines", async () => {
    adding();
    fireEvent.change(keys(), { target: { value: " data.object.id \n\na, b\n" } });
    fireEvent.click(skip());
    create();
    await waitFor(() =>
      expect(createMock).toHaveBeenCalledWith("Orders", undefined, "incremental", undefined, {
        rowKey: { columns: ["data.object.id", "a, b"], keep: "last" },
        skipRepeatedDeliveries: true,
      }),
    );
  });

  it("refuse names the server would refuse, and create nothing", () => {
    adding();
    fireEvent.change(keys(), { target: { value: "id\nid" } });
    create();
    expect(screen.getByRole("alert")).toHaveTextContent("Each key column can be named once.");
    fireEvent.change(keys(), {
      target: { value: Array.from({ length: 11 }, (_, i) => `c${i}`).join("\n") },
    });
    create();
    expect(screen.getByRole("alert")).toHaveTextContent("at most 10");
    expect(createMock).not.toHaveBeenCalled();
  });

  it("name the header for an own system once repeats are skipped, and the signer's id otherwise", () => {
    adding();
    fireEvent.click(skip());
    expect(form()).toHaveTextContent("send a new unique value (a UUID) with each delivery");
    expect(form()).toHaveTextContent("Idempotency-Key");
    fireEvent.click(radio("Stripe"));
    expect(form()).not.toHaveTextContent("Idempotency-Key");
    expect(form()).toHaveTextContent("recognised by Stripe's event id");
    expect(keys()).toHaveAttribute("placeholder", "data.object.id");
  });

  it.each([
    ["Stripe", "", "data.object.id"],
    ["Stripe", "data.object", "id"],
    ["Stripe", "data", "object.id"],
    ["GitHub", "", "issue.id"],
    ["GitHub", "commits", "id"],
    ["GitHub", "issue", "id"],
  ])("give a %s example column that exists under the row path %j", (sender, path, column) => {
    adding();
    fireEvent.click(radio(sender));
    fireEvent.change(screen.getByRole("textbox", { name: /Row path/ }), {
      target: { value: path },
    });
    expect(keys()).toHaveAttribute("placeholder", column);
  });
});
