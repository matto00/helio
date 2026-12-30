// HEL-1025: the folded "Test connection" menu item (below 1100px) reports through a toast; the toast carries the
// same readable message as the inline affordance, led by the connector's name so the toast stays attributable.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import { authReducer } from "../../auth/state/authSlice";
import { resourceFoldersReducer } from "../../folders/state/resourceFoldersSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { testConnection } from "../../sources/services/dataSourceService";
import * as connectorEntityService from "../services/connectorEntityService";
import { connectorsReducer } from "../state/connectorsSlice";
import type { Connector } from "../types/connector";
import { ConnectorsPage } from "./ConnectorsPage";

jest.mock("../../folders/services/resourceFolderService", () =>
  require("../../../app/test/AppMockFactories").resourceFolderServiceMock(),
);
jest.mock("../services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
  createConnector: jest.fn(),
  updateConnector: jest.fn(),
  deleteConnector: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));
jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  testConnection: jest.fn(),
}));

const testConnectionMock = jest.mocked(testConnection);

const stripe: Connector = {
  id: "conn-1",
  ownerId: "u-1",
  name: "Stripe",
  kind: "rest_api",
  baseUrl: "https://api.stripe.com",
  config: { authType: "bearer" },
  createdAt: "2026-08-01T00:00:00Z",
  updatedAt: "2026-08-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
};

function renderNarrowPage() {
  const store = configureStore({
    reducer: {
      auth: authReducer,
      connectors: connectorsReducer,
      toasts: toastsReducer,
      resourceFolders: resourceFoldersReducer,
    },
    preloadedState: {
      connectors: { items: [stripe], status: "idle" as const, error: null, deleteConflict: {} },
    },
  });
  jest.mocked(connectorEntityService.fetchConnectors).mockResolvedValue([stripe]);
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={["/connectors"]}>
        <ConnectorsPage />
      </MemoryRouter>
    </Provider>,
  );
  return store;
}

async function runMenuTest() {
  fireEvent.click(await screen.findByRole("button", { name: "Stripe actions" }));
  fireEvent.click(await screen.findByRole("menuitem", { name: "Test connection" }));
}

describe("ConnectorsPage folded Test connection (HEL-1025)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    // Narrower than the 1100px breakpoint only; every other query (the phone shell) stays off.
    window.matchMedia = jest.fn((query: string) => ({
      matches: query === "(max-width: 1099px)",
      media: query,
      addEventListener: jest.fn(),
      removeEventListener: jest.fn(),
    })) as unknown as typeof window.matchMedia;
  });

  afterEach(() => {
    delete (window as Partial<Window>).matchMedia;
  });

  it("toasts the server's readable message, naming the connector", async () => {
    testConnectionMock.mockResolvedValue({
      ok: false,
      error:
        "The server answered HTTP 301 (Moved Permanently). It redirects to https://api.example.com: check the base URL.",
    });
    const store = renderNarrowPage();
    await runMenuTest();
    await waitFor(() => expect(store.getState().toasts.items).toHaveLength(1));
    const toast = store.getState().toasts.items[0];
    expect(toast.variant).toBe("error");
    expect(toast.message).toBe(
      'Connection to "Stripe" failed: The server answered HTTP 301 (Moved Permanently). It redirects to https://api.example.com: check the base URL.',
    );
  });

  it("uses the shared could-not-run line when the request throws", async () => {
    testConnectionMock.mockRejectedValue(new Error("network down"));
    const store = renderNarrowPage();
    await runMenuTest();
    await waitFor(() => expect(store.getState().toasts.items).toHaveLength(1));
    expect(store.getState().toasts.items[0].message).toBe(
      'Connection to "Stripe" failed: The connection test could not run. Try again.',
    );
  });
});
