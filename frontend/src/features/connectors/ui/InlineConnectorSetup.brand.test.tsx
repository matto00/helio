// HEL-514 D3: InlineConnectorSetup creates with the kind of the brand it is given (not a hard-coded rest_api), and both
// proposal-review callers pass the generic REST brand (a draft carries no brand).

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";

import { FALLBACK_CONNECTOR_BRANDS, type ConnectorBrand } from "../connectorBrands";
import { connectorsReducer } from "../state/connectorsSlice";
import type { UnresolvedConnectorRef } from "../../proposals/utils/unresolvedConnectorRefs";
import { InlineConnectorSetup } from "./InlineConnectorSetup";
import { httpClient } from "../../../services/httpClient";

jest.mock("../../../services/httpClient", () => ({
  httpClient: {
    get: jest.fn(),
    post: jest.fn(),
    patch: jest.fn(),
    put: jest.fn(),
    delete: jest.fn(),
  },
}));
const post = (httpClient as unknown as { post: jest.Mock }).post;

const reference: UnresolvedConnectorRef = {
  key: "k1",
  draft: {
    name: "Warehouse",
    baseUrl: "https://db.example.test",
    authType: "none",
    retrievalInstructions: "x",
  },
};
// Only the kind matters here; the form offers none/bearer/api_key, so the brand allows those (the shipped sql brand allows only basic).
const sqlBrand: ConnectorBrand = {
  ...(FALLBACK_CONNECTOR_BRANDS.find((b) => b.id === "sql") as ConnectorBrand),
  authTypes: ["none", "bearer", "api_key"],
};

describe("InlineConnectorSetup brand", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    post.mockResolvedValue({ data: { id: "conn-new", name: "Warehouse" } });
  });

  it("creates with the kind of the brand it is given", async () => {
    render(
      <Provider store={configureStore({ reducer: { connectors: connectorsReducer } })}>
        <InlineConnectorSetup brand={sqlBrand} reference={reference} onResolved={jest.fn()} />
      </Provider>,
    );
    fireEvent.click(screen.getByRole("button", { name: /create connector/i }));
    await waitFor(() => expect(post).toHaveBeenCalledTimes(1));
    expect(post.mock.calls[0][1]).toMatchObject({ kind: "sql" });
  });

  describe("a brand with an oauthProvider (the three behaviours the spec and README name)", () => {
    const oauthBrand: ConnectorBrand = {
      id: "acme_sheets",
      displayName: "Acme Sheets",
      kind: "rest_api",
      transport: "http",
      authTypes: ["oauth2"],
      icon: { type: "generic", key: "sheet" },
      defaultBaseUrl: "https://sheets.example.test/v4",
      oauthProvider: "acme_provider",
    };
    const bareReference: UnresolvedConnectorRef = { key: "k2", draft: null } as never;

    function renderOauth() {
      render(
        <Provider store={configureStore({ reducer: { connectors: connectorsReducer } })}>
          <InlineConnectorSetup
            brand={oauthBrand}
            reference={bareReference}
            onResolved={jest.fn()}
          />
        </Provider>,
      );
    }

    it("pre-fills the brand's defaultBaseUrl, read-only, and shows no credential field", () => {
      renderOauth();
      const baseUrl = screen.getByLabelText("Base URL") as HTMLInputElement;
      expect(baseUrl.value).toBe("https://sheets.example.test/v4");
      expect(baseUrl.readOnly).toBe(true);
      expect(screen.queryByLabelText(/credential|api key|token/i)).toBeNull();
    });

    it("creates with authType oauth2, config.oauthProvider and config.brand, and an empty credential", async () => {
      renderOauth();
      fireEvent.change(screen.getByLabelText("Name"), { target: { value: "My sheets" } });
      fireEvent.click(screen.getByRole("button", { name: /create connector/i }));
      await waitFor(() => expect(post).toHaveBeenCalledTimes(1));
      expect(post.mock.calls[0][1]).toMatchObject({
        kind: "rest_api",
        baseUrl: "https://sheets.example.test/v4",
        config: { authType: "oauth2", oauthProvider: "acme_provider", brand: "acme_sheets" },
        credential: "",
      });
    });
  });

  it("limits the auth types to the brand's (a brand that allows only bearer offers no other)", () => {
    const bearerOnly: ConnectorBrand = { ...sqlBrand, id: "acme_api", authTypes: ["bearer"] };
    render(
      <Provider store={configureStore({ reducer: { connectors: connectorsReducer } })}>
        <InlineConnectorSetup brand={bearerOnly} reference={reference} onResolved={jest.fn()} />
      </Provider>,
    );
    fireEvent.click(screen.getByRole("combobox", { name: "Authentication type" }));
    const labels = screen.getAllByRole("option").map((o) => o.textContent);
    expect(labels).toEqual(["Bearer token"]);
  });
});
