// HEL-514 D3: CreateConnectorModal takes a brand. A brand with an OAuth provider pins the base URL, takes no credential and
// stores config.brand + config.oauthProvider; the kind and the offered auth types come from the brand; no brand id is special-cased.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { Provider } from "react-redux";

import { toastsReducer } from "../../toasts/state/toastsSlice";
import { FALLBACK_CONNECTOR_BRANDS, type ConnectorBrand } from "../connectorBrands";
import * as connectorEntityService from "../services/connectorEntityService";
import { connectorsReducer } from "../state/connectorsSlice";
import type { Connector } from "../types/connector";
import { CreateConnectorModal } from "./CreateConnectorModal";

jest.mock("../services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
  createConnector: jest.fn(),
  updateConnector: jest.fn(),
  deleteConnector: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));
const createMock = jest.mocked(connectorEntityService.createConnector);

const acmeOAuth: ConnectorBrand = {
  id: "acme_sheets",
  displayName: "Acme Sheets",
  kind: "rest_api",
  transport: "http",
  authTypes: ["oauth2"],
  icon: { type: "generic", key: "sheet" },
  defaultBaseUrl: "https://sheets.example.test/v4",
  oauthProvider: "acme_provider",
};
// A generic brand of a kind other than rest_api (no-auth, so the modal can submit it as is).
const sqlBrand: ConnectorBrand = {
  ...(FALLBACK_CONNECTOR_BRANDS.find((b) => b.id === "sql") as ConnectorBrand),
  authTypes: ["none"],
};
const restBrand = FALLBACK_CONNECTOR_BRANDS.find((b) => b.id === "rest_api") as ConnectorBrand;
const limitedBrand: ConnectorBrand = {
  ...restBrand,
  id: "acme_http",
  authTypes: ["none", "bearer"],
};

const created = { id: "conn-new", name: "Mine" } as Connector;

function renderModal(brand: ConnectorBrand) {
  const store = configureStore({
    reducer: { connectors: connectorsReducer, toasts: toastsReducer },
  });
  return render(
    <Provider store={store}>
      <CreateConnectorModal brand={brand} onClose={jest.fn()} />
    </Provider>,
  );
}
const dialog = () => screen.getByRole("dialog");

beforeEach(() => {
  jest.clearAllMocks();
  createMock.mockResolvedValue(created);
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
    this.dispatchEvent(new Event("close"));
  });
});

describe("CreateConnectorModal with an OAuth brand", () => {
  it("pre-fills the pinned base URL read-only and shows no credential or authentication field", () => {
    renderModal(acmeOAuth);
    const base = within(dialog()).getByLabelText("Base URL") as HTMLInputElement;
    expect(base.value).toBe("https://sheets.example.test/v4");
    expect(base.readOnly).toBe(true);
    expect(within(dialog()).queryByText("Authentication")).toBeNull();
    expect(within(dialog()).queryByLabelText(/token value|API key value/i)).toBeNull();
  });

  it("creates with the brand's kind, config.brand, config.oauthProvider, authType oauth2 and an empty credential", async () => {
    renderModal(acmeOAuth);
    fireEvent.change(within(dialog()).getByLabelText("Name"), { target: { value: "Mine" } });
    fireEvent.click(within(dialog()).getByRole("button", { name: "Create connector" }));
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    expect(createMock.mock.calls[0][0]).toEqual({
      name: "Mine",
      kind: "rest_api",
      baseUrl: "https://sheets.example.test/v4",
      config: { authType: "oauth2", oauthProvider: "acme_provider", brand: "acme_sheets" },
      credential: "",
    });
  });
});

describe("CreateConnectorModal with a generic brand", () => {
  it("the generic REST brand still creates a plain connector: no brand key, editable base URL, full auth choice", async () => {
    renderModal(restBrand);
    expect((within(dialog()).getByLabelText("Base URL") as HTMLInputElement).readOnly).toBe(false);
    fireEvent.change(within(dialog()).getByLabelText("Name"), { target: { value: "Mine" } });
    fireEvent.change(within(dialog()).getByLabelText("Base URL"), {
      target: { value: "https://api.example.test" },
    });
    fireEvent.click(within(dialog()).getByRole("button", { name: "Create connector" }));
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    expect(createMock.mock.calls[0][0].config).toEqual({ authType: "none" });
    expect(createMock.mock.calls[0][0].kind).toBe("rest_api");
  });

  it("takes the kind from the brand, not a hard-coded rest_api", async () => {
    renderModal(sqlBrand);
    fireEvent.change(within(dialog()).getByLabelText("Name"), { target: { value: "Mine" } });
    fireEvent.change(within(dialog()).getByLabelText("Base URL"), {
      target: { value: "https://db.example.test" },
    });
    fireEvent.click(within(dialog()).getByRole("button", { name: "Create connector" }));
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    expect(createMock.mock.calls[0][0].kind).toBe("sql");
    expect(createMock.mock.calls[0][0].config).not.toHaveProperty("brand");
  });
});

describe("CreateConnectorModal name placeholder", () => {
  it("a branded connector's example name is not the generic 'e.g. Stripe'", () => {
    renderModal(acmeOAuth);
    const name = within(dialog()).getByLabelText("Name") as HTMLInputElement;
    expect(name.placeholder).not.toBe("e.g. Stripe");
    expect(name.placeholder).toContain(acmeOAuth.displayName);
  });

  it("the generic REST brand keeps 'e.g. Stripe'", () => {
    renderModal(FALLBACK_CONNECTOR_BRANDS[0]);
    expect((within(dialog()).getByLabelText("Name") as HTMLInputElement).placeholder).toBe(
      "e.g. Stripe",
    );
  });
});

describe("CreateConnectorModal auth types", () => {
  it("offers only the auth types the brand lists", () => {
    renderModal(limitedBrand);
    fireEvent.click(within(dialog()).getByRole("combobox", { name: "Authentication type" }));
    const labels = screen.getAllByRole("option").map((o) => o.textContent);
    expect(labels).toEqual(["No auth", "Bearer token"]);
  });

  it("stores a non-generic non-OAuth brand id as config.brand", async () => {
    renderModal(limitedBrand);
    fireEvent.change(within(dialog()).getByLabelText("Name"), { target: { value: "Mine" } });
    fireEvent.change(within(dialog()).getByLabelText("Base URL"), {
      target: { value: "https://api.example.test" },
    });
    fireEvent.click(within(dialog()).getByRole("button", { name: "Create connector" }));
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    expect(createMock.mock.calls[0][0].config).toEqual({ authType: "none", brand: "acme_http" });
  });
});
