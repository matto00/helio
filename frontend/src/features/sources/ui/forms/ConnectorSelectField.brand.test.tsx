// HEL-514 D2/D3: the connector picker filters by the DERIVED brand. A connector stored before brands existed, whose provider is
// the brand's, is listed under that brand and not under generic REST; the empty-state wording comes from the brand.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen } from "@testing-library/react";
import { Provider } from "react-redux";

import {
  FALLBACK_CONNECTOR_BRANDS,
  type ConnectorBrand,
} from "../../../connectors/connectorBrands";
import { connectorsReducer } from "../../../connectors/state/connectorsSlice";
import type { Connector } from "../../../connectors/types/connector";
import { ConnectorSelectField } from "./ConnectorSelectField";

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
const brands = [...FALLBACK_CONNECTOR_BRANDS, acmeOAuth];
const restBrand = FALLBACK_CONNECTOR_BRANDS[0];

function make(id: string, name: string, config: Connector["config"]): Connector {
  return {
    id,
    ownerId: "u1",
    name,
    kind: "rest_api",
    baseUrl: "https://x.example.test",
    config,
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
    dependentCount: 0,
    pending: false,
  };
}
const plain = make("c-plain", "Stripe", { authType: "bearer" });
const oldOAuth = make("c-old", "Old sheet", { authType: "oauth2", oauthProvider: "acme_provider" });
const storedBrand = make("c-new", "New sheet", {
  authType: "oauth2",
  oauthProvider: "acme_provider",
  brand: "acme_sheets",
});

function renderField(
  items: Connector[],
  brand: ConnectorBrand,
  selected: Connector | null = null,
  brandList: readonly ConnectorBrand[] = brands,
) {
  const store = configureStore({
    reducer: { connectors: connectorsReducer },
    preloadedState: {
      connectors: { items, status: "succeeded" as const, error: null, deleteConflict: {} },
    },
  });
  render(
    <Provider store={store}>
      <ConnectorSelectField
        brand={brand}
        brands={brandList}
        connector={selected}
        onChange={() => {}}
      />
    </Provider>,
  );
}
const optionLabels = () => screen.getAllByRole("option").map((o) => o.textContent ?? "");

describe("ConnectorSelectField filters by the derived brand", () => {
  it("under the OAuth brand: lists the stored-brand connector and the pre-brand one, not the plain REST connector", () => {
    renderField([plain, oldOAuth, storedBrand], acmeOAuth);
    fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
    const labels = optionLabels().join("|");
    expect(labels).toContain("New sheet");
    expect(labels).toContain("Old sheet");
    expect(labels).not.toContain("Stripe");
  });

  it("under generic REST: the OAuth connectors (old and new) are NOT listed", () => {
    renderField([plain, oldOAuth, storedBrand], restBrand);
    fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
    const labels = optionLabels().join("|");
    expect(labels).toContain("Stripe");
    expect(labels).not.toContain("Old sheet");
    expect(labels).not.toContain("New sheet");
  });

  it("for a brand with an oauthProvider the selected-connector note says it reads with the connected account, not a saved credential", () => {
    renderField([storedBrand], acmeOAuth, storedBrand);
    expect(screen.queryByText(/saved credential/)).toBeNull();
    // True before a grant exists too: it names the account and says it is used once connected.
    expect(
      screen.getByText(/read with your Acme Sheets account, once you connect it/),
    ).toBeTruthy();
  });

  it("a brand without an oauthProvider keeps the saved-credential note", () => {
    renderField([plain], restBrand, plain);
    expect(screen.getByText(/saved credential is applied automatically/)).toBeTruthy();
  });

  it("a non-generic brand's picker rows show the connector name only; generic REST keeps '(rest_api)'", () => {
    renderField([storedBrand], acmeOAuth);
    fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
    expect(optionLabels().join("|")).not.toContain("(rest_api)");
  });

  it("the generic REST picker rows keep the kind", () => {
    renderField([plain], restBrand);
    fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
    expect(optionLabels().join("|")).toContain("Stripe (rest_api)");
  });

  it("the empty state names the brand", () => {
    renderField([plain], acmeOAuth);
    expect(screen.getAllByText(/No Acme Sheets Connector/i).length).toBeGreaterThan(0);
  });

  it("the generic REST empty state keeps its wording", () => {
    renderField([], restBrand);
    expect(screen.getAllByText(/no REST Connector/i).length).toBeGreaterThan(0);
  });
});

// HEL-2216 D7a: while a brand's feature is off for the user, the server's brand list lacks it. A connector stored under that brand
// must not fall back to generic REST (picking it is refused server-side); it is offered under no tile. It stays on the Connectors page.
describe("ConnectorSelectField with a stored connector whose brand is not in the visible list (HEL-2216)", () => {
  const visible = FALLBACK_CONNECTOR_BRANDS;

  it("does not offer a stored OAuth-brand connector, or a pre-brand OAuth one, under generic REST", () => {
    renderField([plain, oldOAuth, storedBrand], restBrand, null, visible);
    fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
    const labels = optionLabels().join("|");
    expect(labels).toContain("Stripe");
    expect(labels).not.toContain("Old sheet");
    expect(labels).not.toContain("New sheet");
  });

  it("still offers a plain bearer connector under generic REST", () => {
    renderField([plain], restBrand, null, visible);
    fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
    expect(optionLabels().join("|")).toContain("Stripe (rest_api)");
  });
});
