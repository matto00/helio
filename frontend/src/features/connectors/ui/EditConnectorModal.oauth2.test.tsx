// HEL-504: a Google Sheets connector (authType "oauth2") lists with a label and offers no credential rotation.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen } from "@testing-library/react";
import { Provider } from "react-redux";

import { toastsReducer } from "../../toasts/state/toastsSlice";
import { connectorsReducer } from "../state/connectorsSlice";
import type { Connector } from "../types/connector";
import { authTypeLabel } from "./ConnectorRow";
import { EditConnectorModal } from "./EditConnectorModal";

jest.mock("../services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
  createConnector: jest.fn(),
  updateConnector: jest.fn(),
  deleteConnector: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));

const sheets: Connector = {
  id: "conn-s",
  ownerId: "u-1",
  name: "Budget sheet",
  kind: "rest_api",
  baseUrl: "https://sheets.googleapis.com/v4",
  config: { authType: "oauth2", oauthProvider: "google_sheets" },
  createdAt: "2026-12-01T00:00:00Z",
  updatedAt: "2026-12-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
};

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn();
});

describe("oauth2 connector", () => {
  it("is labelled by its provider", () => {
    expect(authTypeLabel(sheets)).toBe("Google Sheets");
    expect(authTypeLabel({ ...sheets, config: { authType: "oauth2" } })).toBe("OAuth");
  });

  it("offers no Replace credential button in the edit modal", () => {
    const store = configureStore({
      reducer: { connectors: connectorsReducer, toasts: toastsReducer },
    });
    render(
      <Provider store={store}>
        <EditConnectorModal connector={sheets} onClose={jest.fn()} />
      </Provider>,
    );
    expect(screen.getByText(/connected Google account/)).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Replace credential" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
  });
});
