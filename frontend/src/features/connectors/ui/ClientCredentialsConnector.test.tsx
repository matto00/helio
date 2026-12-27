// HEL-595: the create form, the in-chat setup, the edit form and the completion page of an OAuth 2.0 client-credentials connector.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { AxiosError, type AxiosResponse } from "axios";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import fixture from "../../../../../shared-test-fixtures/connectors/client-credentials.json";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { FALLBACK_CONNECTOR_BRANDS, type ConnectorBrand } from "../connectorBrands";
import * as completionService from "../services/connectorCompletionService";
import * as entityService from "../services/connectorEntityService";
import { connectorsReducer } from "../state/connectorsSlice";
import type { Connector, ConnectorConfig } from "../types/connector";
import { ConnectorCompletionPage } from "./ConnectorCompletionPage";
import { authTypeLabel } from "./ConnectorRow";
import { CreateConnectorModal } from "./CreateConnectorModal";
import { EditConnectorModal } from "./EditConnectorModal";
import { InlineConnectorSetup } from "./InlineConnectorSetup";

jest.mock("../services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
  createConnector: jest.fn(),
  updateConnector: jest.fn(),
  deleteConnector: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));
jest.mock("../services/connectorCompletionService", () => ({
  completeConnector: jest.fn(),
  getPendingConnectorAuthShape: jest.fn(),
}));

const createMock = jest.mocked(entityService.createConnector);
const rotateMock = jest.mocked(entityService.rotateConnectorCredential);
const updateMock = jest.mocked(entityService.updateConnector);

const restBrand = FALLBACK_CONNECTOR_BRANDS.find((b) => b.id === "rest_api") as ConnectorBrand;
const request = fixture.createRequest;
const block = request.config.clientCredentials;

const stored: Connector = {
  id: "c1",
  ownerId: "u1",
  name: request.name,
  kind: "rest_api",
  baseUrl: request.baseUrl,
  config: request.config as ConnectorConfig,
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
};

function withStore(node: React.ReactNode) {
  const store = configureStore({
    reducer: { connectors: connectorsReducer, toasts: toastsReducer },
  });
  return render(<Provider store={store}>{node}</Provider>);
}

const type = (label: string | RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });

function chooseClientCredentials() {
  fireEvent.click(screen.getByRole("combobox", { name: "Authentication type" }));
  fireEvent.click(screen.getByRole("option", { name: "OAuth 2.0 client credentials" }));
}

function fillSignIn() {
  type("Token URL", block.tokenUrl);
  type("Client ID", block.clientId);
  type(/^Scope/, block.scope);
  type("Client secret", request.credential);
}

beforeEach(() => {
  jest.clearAllMocks();
  createMock.mockResolvedValue(stored);
  rotateMock.mockResolvedValue(stored);
  updateMock.mockResolvedValue(stored);
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
    this.dispatchEvent(new Event("close"));
  });
});

describe("creating a client-credentials connector", () => {
  it("sends the request of the shared client-server fixture", async () => {
    withStore(<CreateConnectorModal brand={restBrand} onClose={jest.fn()} />);
    type("Name", request.name);
    type("Base URL", request.baseUrl);
    chooseClientCredentials();
    fillSignIn();
    expect(screen.getByLabelText("Client secret")).toHaveAttribute("type", "password");
    fireEvent.click(screen.getByRole("button", { name: "Create connector" }));
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    expect(createMock).toHaveBeenCalledWith(request);
  });

  it("asks for the token URL, client ID and secret before sending", () => {
    withStore(<CreateConnectorModal brand={restBrand} onClose={jest.fn()} />);
    type("Name", request.name);
    type("Base URL", request.baseUrl);
    chooseClientCredentials();
    fireEvent.click(screen.getByRole("button", { name: "Create connector" }));
    expect(
      screen.getByText("A token URL, client ID and client secret are required."),
    ).toBeVisible();
    expect(createMock).not.toHaveBeenCalled();
  });

  it("builds the same config in the in-chat setup", async () => {
    withStore(
      <InlineConnectorSetup
        brand={restBrand}
        reference={{ key: "k", draft: undefined, danglingConnectorId: "gone" }}
        onResolved={jest.fn()}
      />,
    );
    type("Name", request.name);
    type("Base URL", request.baseUrl);
    chooseClientCredentials();
    fillSignIn();
    fireEvent.click(screen.getByRole("button", { name: "Create connector" }));
    await waitFor(() => expect(createMock).toHaveBeenCalledWith(request));
  });

  it("labels the listed connector", () => {
    expect(authTypeLabel(stored)).toBe("OAuth client credentials");
  });
});

describe("editing a client-credentials connector", () => {
  const renderEdit = () => withStore(<EditConnectorModal connector={stored} onClose={jest.fn()} />);

  it("shows the settings read-only and one action to change them", () => {
    renderEdit();
    expect(screen.getByLabelText("Token URL")).toHaveValue(block.tokenUrl);
    expect(screen.getByLabelText("Token URL")).toHaveAttribute("readonly");
    expect(screen.getByLabelText("Client ID")).toHaveAttribute("readonly");
    expect(screen.queryByLabelText("Client secret")).toBeNull();
    expect(screen.getByRole("button", { name: "Change sign-in settings" })).toBeVisible();
    expect(screen.queryByRole("button", { name: "Replace credential" })).toBeNull();
    expect(screen.getByText("The client secret is never shown again.")).toBeVisible();
  });

  it("points to that action when the base URL moves to another host, not for a path", () => {
    renderEdit();
    type("Base URL", "https://api.example.test/v2");
    expect(screen.queryByText(/Another host needs the client secret/)).toBeNull();
    type("Base URL", "https://other.example.test/v1");
    expect(screen.getByText(/Another host needs the client secret/)).toBeVisible();
  });

  it("cannot save a base URL on another host from this form", () => {
    renderEdit();
    const save = screen.getByRole("button", { name: "Save changes" });
    type("Base URL", "https://api.example.test/v2");
    expect(save).toBeEnabled();
    type("Base URL", "https://other.example.test/v1");
    expect(save).toBeDisabled();
    fireEvent.submit(save.closest("dialog")!.querySelector("form")!);
    expect(updateMock).not.toHaveBeenCalled();
  });

  it("cannot submit a changed token URL without the secret, then sends one request", async () => {
    renderEdit();
    fireEvent.click(screen.getByRole("button", { name: "Change sign-in settings" }));
    const dialog = screen.getByRole("dialog");
    type("Token URL", "https://auth2.example.test/token");
    expect(within(dialog).getByText(/^The old client secret is permanently deleted/)).toBeVisible();
    const save = within(dialog).getByRole("button", { name: "Save sign-in settings" });
    expect(save).toBeDisabled();
    type("Client secret", "next-secret");
    fireEvent.click(save);
    await waitFor(() => expect(rotateMock).toHaveBeenCalledTimes(1));
    expect(rotateMock).toHaveBeenCalledWith("c1", {
      credential: "next-secret",
      baseUrl: stored.baseUrl,
      expectedBaseUrl: stored.baseUrl,
      clientCredentials: { ...block, tokenUrl: "https://auth2.example.test/token" },
      expectedTokenUrl: block.tokenUrl,
    });
    expect(updateMock).not.toHaveBeenCalled();
  });

  const conflict = () =>
    new AxiosError("Request failed", "ERR_BAD_REQUEST", undefined, undefined, {
      status: 409,
      data: { message: "This connector changed while you were editing it: reload and try again" },
    } as unknown as AxiosResponse);

  async function submitSignIn() {
    renderEdit();
    fireEvent.click(screen.getByRole("button", { name: "Change sign-in settings" }));
    type("Client secret", "next-secret");
    fireEvent.click(screen.getByRole("button", { name: "Save sign-in settings" }));
    await waitFor(() => expect(rotateMock).toHaveBeenCalledTimes(1));
  }

  it("reads the connector again after a 409 and sends the addresses it then shows", async () => {
    const tokenUrl = "https://auth2.example.test/token";
    rotateMock.mockRejectedValueOnce(conflict());
    jest.mocked(entityService.fetchConnectors).mockResolvedValue([
      {
        ...stored,
        config: {
          ...stored.config,
          clientCredentials: { ...block, tokenUrl },
        } as ConnectorConfig,
      },
    ]);
    await submitSignIn();
    expect(
      await screen.findByText(
        "This connector's token URL changed to https://auth2.example.test. Check it, then try again.",
      ),
    ).toBeVisible();
    expect(screen.getByLabelText("Token URL")).toHaveValue(tokenUrl);
    expect(screen.getByLabelText("Client secret")).toHaveValue("next-secret");

    fireEvent.click(screen.getByRole("button", { name: "Save sign-in settings" }));
    await waitFor(() => expect(rotateMock).toHaveBeenCalledTimes(2));
    expect(rotateMock.mock.calls[1][1]).toMatchObject({
      expectedTokenUrl: tokenUrl,
      clientCredentials: { ...block, tokenUrl },
    });
  });

  it("shows the server's message for a 409 that changed neither address", async () => {
    rotateMock.mockRejectedValueOnce(conflict());
    jest.mocked(entityService.fetchConnectors).mockResolvedValue([stored]);
    await submitSignIn();
    expect(await screen.findByText(/reload and try again/)).toBeVisible();
  });
});

describe("the edit form after its sign-in settings were saved", () => {
  it("shows the saved settings and base URL, not the ones it was opened with", async () => {
    const tokenUrl = "https://auth2.example.test/token";
    const baseUrl = "https://other.example.test/v1";
    rotateMock.mockResolvedValue({
      ...stored,
      baseUrl,
      config: { ...stored.config, clientCredentials: { ...block, tokenUrl } } as ConnectorConfig,
    });
    const store = configureStore({
      reducer: { connectors: connectorsReducer, toasts: toastsReducer },
      preloadedState: {
        connectors: {
          items: [stored],
          status: "succeeded" as const,
          error: null,
          deleteConflict: {},
        },
      },
    });
    render(
      <Provider store={store}>
        <EditConnectorModal connector={stored} onClose={jest.fn()} />
      </Provider>,
    );
    type("Base URL", baseUrl);
    fireEvent.click(screen.getByRole("button", { name: "Change sign-in settings" }));
    type("Token URL", tokenUrl);
    type("Client secret", "next-secret");
    fireEvent.click(screen.getByRole("button", { name: "Save sign-in settings" }));

    expect(await screen.findByRole("button", { name: "Save changes" })).toBeVisible();
    expect(screen.getByLabelText("Token URL")).toHaveValue(tokenUrl);
    expect(screen.getByLabelText("Base URL")).toHaveValue(baseUrl);
    expect(screen.queryByText(/Another host needs the client secret/)).toBeNull();
  });
});

describe("completing a client-credentials connector", () => {
  it("asks for the client secret and says where it will be sent", async () => {
    jest
      .mocked(completionService.getPendingConnectorAuthShape)
      .mockResolvedValue(fixture.lookupResponse);
    render(
      <MemoryRouter initialEntries={["/connectors/complete#token=t"]}>
        <ConnectorCompletionPage />
      </MemoryRouter>,
    );
    expect(await screen.findByLabelText("Client secret")).toHaveAttribute("type", "password");
    expect(screen.getByText("https://auth.example.test")).toBeVisible();
    expect(screen.getByText("billing-reader")).toBeVisible();
    // Both addresses of the shared fixture, each in its own labelled row.
    expect(screen.getByText("Client secret goes to")).toBeVisible();
    expect(screen.getByText("Access token goes to")).toBeVisible();
    expect(screen.getByText("https://api.example.test")).toBeVisible();
  });
});
