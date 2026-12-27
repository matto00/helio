// HEL-2271: the service choice of the Incoming webhook form.

import { fireEvent, screen, waitFor, within } from "@testing-library/react";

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
  const onCreated = jest.fn();
  renderWithStore(
    <WebhookSourceForm
      brand={brand}
      brands={[brand]}
      name="Events"
      formId="webhook-signed-form"
      onSubmitStart={jest.fn()}
      onNameMissing={jest.fn()}
      onCreated={onCreated}
      onClose={jest.fn()}
    />,
  );
  return onCreated;
}

const choose = (name: string) => fireEvent.click(screen.getByRole("radio", { name }));

beforeEach(() => jest.clearAllMocks());

describe("WebhookSourceForm, who sends the data", () => {
  it("offers the own system, GitHub and Stripe, with the own system chosen", () => {
    renderForm();
    const group = screen.getByRole("radiogroup", { name: "Who sends the data?" });
    expect(group).toHaveTextContent("Your own system");
    expect(screen.getByRole("radio", { name: "Your own system" })).toBeChecked();
    expect(within(group).getAllByRole("radio")).toHaveLength(3);
  });

  it.each([
    ["GitHub", "commits", /commits gives one row per commit/],
    ["Stripe", "data.object", /data\.object gives the object/],
  ])("shows %s's row-path hint and drops the token wording", (label, placeholder, hint) => {
    renderForm();
    choose(label);
    expect(screen.getByLabelText("Row path (optional)")).toHaveAttribute(
      "placeholder",
      placeholder,
    );
    expect(screen.getByText(hint)).toBeInTheDocument();
    expect(document.body).not.toHaveTextContent(/Authorization header/);
  });

  // Helio makes GitHub's secret; Stripe's is Stripe's own, and the owner brings it.
  it("says where each service's secret comes from", () => {
    renderForm();
    const form = screen.getByRole("button", { name: "Create source" }).closest("form")!;
    choose("GitHub");
    expect(form).toHaveTextContent(
      "open the source to get its delivery URL, the set-up steps and the signing secret.",
    );
    choose("Stripe");
    expect(form).toHaveTextContent(
      "open the source to get its delivery URL and the set-up steps, and to paste the signing secret Stripe shows you.",
    );
    expect(form).not.toHaveTextContent("and the signing secret.");
  });

  it.each([
    ["GitHub", "github"],
    ["Stripe", "stripe"],
  ])("creates a %s source with its service", async (label, service) => {
    createMock.mockResolvedValue({ source: { id: "w1", name: "Events" } } as never);
    const onCreated = renderForm();
    choose(label);
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    await waitFor(() => expect(onCreated).toHaveBeenCalledWith("w1"));
    expect(createMock).toHaveBeenCalledWith("Events", undefined, undefined, service);
  });
});
