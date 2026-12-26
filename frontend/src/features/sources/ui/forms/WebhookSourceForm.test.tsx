// HEL-604: the Incoming webhook source form and its flag gate. A push source has nothing to fetch or test: the form only names it and,
// optionally, says where in each delivery the rows are.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import brandsOn from "../../../../../../shared-test-fixtures/connector-brands/brands.json";
import { renderWithStore } from "../../../../test/renderWithStore";
import { sheetsOnUser } from "../../../../test/sheetsOn";
import type { ConnectorBrand } from "../../../connectors/connectorBrands";
import { listConnectorBrands } from "../../services/connectorService";
import { createWebhookSource } from "../../services/dataSourceServiceWebhook";
import { AddSourceModal } from "../AddSourceModal";
import { BRAND_FORMS } from "../brandForms";
import { WebhookSourceForm } from "./WebhookSourceForm";

jest.mock("../../../connectors/services/connectorEntityService", () =>
  require("../../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../../services/connectorService", () =>
  require("../../test/AddSourceModalMockFactories").connectorServiceMock(),
);
jest.mock("../../services/dataSourceService", () =>
  require("../../test/AddSourceModalMockFactories").dataSourceServiceMock(),
);
jest.mock("../../services/dataSourceServiceWebhook", () => ({ createWebhookSource: jest.fn() }));

const createMock = jest.mocked(createWebhookSource);
const brand = (brandsOn as ConnectorBrand[]).find((b) => b.id === "webhook") as ConnectorBrand;

function renderForm(name = "Orders") {
  const props = {
    brand,
    brands: [brand],
    name,
    formId: "webhook-test-form",
    onSubmitStart: jest.fn(),
    onNameMissing: jest.fn(),
    onCreated: jest.fn(),
    onClose: jest.fn(),
  };
  renderWithStore(<WebhookSourceForm {...props} />);
  return props;
}

const rowPath = () => screen.getByLabelText("Row path (optional)");
const submit = () => fireEvent.click(screen.getByRole("button", { name: "Create source" }));

beforeEach(() => jest.clearAllMocks());

describe("WebhookSourceForm", () => {
  it("is the form of the webhook brand, behind the webhookSource feature, with a plain label and icon", () => {
    expect(BRAND_FORMS.webhook?.feature).toBe("webhookSource");
    expect(BRAND_FORMS.webhook?.ownsFooter).toBe(true);
    expect(brand.displayName).toBe("Incoming webhook");
    expect(brand.icon).toEqual({ type: "generic", key: "webhook" });
  });

  it("says what a sender must be able to do, and that signature-only senders are not supported", () => {
    renderForm();
    const form = screen.getByRole("button", { name: "Create source" }).closest("form")!;
    expect(form).toHaveTextContent(/Authorization header/);
    expect(form).toHaveTextContent(/HMAC.*not supported/i);
  });

  it("asks for a name before anything is sent", () => {
    const p = renderForm("");
    submit();
    expect(p.onNameMissing).toHaveBeenCalled();
    expect(createMock).not.toHaveBeenCalled();
  });

  it.each([".items", "data.", "a..b", "x".repeat(201)])(
    "refuses the row path %p without a request",
    (value) => {
      renderForm();
      fireEvent.change(rowPath(), { target: { value } });
      submit();
      expect(screen.getByRole("alert")).toHaveTextContent(/dot-separated|200/i);
      expect(createMock).not.toHaveBeenCalled();
    },
  );

  it("creates with the trimmed name and row path, then closes", async () => {
    createMock.mockResolvedValue({ source: { id: "w1", name: "Orders" } } as never);
    const p = renderForm(" Orders ");
    fireEvent.change(rowPath(), { target: { value: " data.items " } });
    submit();
    await waitFor(() => expect(p.onCreated).toHaveBeenCalledWith("w1"));
    expect(createMock).toHaveBeenCalledWith("Orders", "data.items");
    expect(p.onClose).toHaveBeenCalled();
  });

  it("sends no row path when the field is left empty", async () => {
    createMock.mockResolvedValue({ source: { id: "w1", name: "Orders" } } as never);
    const p = renderForm();
    submit();
    await waitFor(() => expect(p.onCreated).toHaveBeenCalledWith("w1"));
    expect(createMock).toHaveBeenCalledWith("Orders", undefined);
  });

  it("disables Create while the request is pending", () => {
    createMock.mockReturnValue(new Promise(() => {}) as never);
    renderForm();
    submit();
    expect(screen.getByRole("button", { name: "Creating…" })).toBeDisabled();
  });

  it("announces the server's refusal as an alert and moves focus to it", async () => {
    createMock.mockRejectedValue({
      isAxiosError: true,
      response: { data: { error: "Incoming webhook sources are not available on your account." } },
    });
    renderForm();
    submit();
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("not available on your account");
    await waitFor(() => expect(alert).toHaveFocus());
  });
});

describe("the Add source picker and the webhookSource flag", () => {
  beforeEach(() => {
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
    });
    jest.mocked(listConnectorBrands).mockResolvedValue([
      ...(brandsOn as ConnectorBrand[]),
      {
        id: "loaded_marker",
        displayName: "Loaded marker",
        kind: "csv",
        transport: "file",
        authTypes: ["none"],
        icon: { type: "generic", key: "file" },
      },
    ]);
  });

  const open = (features: Record<string, boolean>) =>
    renderWithStore(<AddSourceModal onClose={jest.fn()} />, {
      auth: { status: "authenticated", currentUser: sheetsOnUser({ features }) },
    });

  it.each([
    ["false", { webhookSource: false }],
    ["missing", {}],
  ])("shows no tile when the flag is %s for the user", async (_l, features) => {
    open(features);
    await screen.findByRole("radio", { name: "Loaded marker" });
    expect(screen.queryByRole("radio", { name: "Incoming webhook" })).not.toBeInTheDocument();
  });

  it("shows the tile, and then the form, when the flag is on", async () => {
    open({ webhookSource: true });
    fireEvent.click(await screen.findByRole("radio", { name: "Incoming webhook" }));
    expect(await screen.findByLabelText("Row path (optional)")).toBeInTheDocument();
  });
});
