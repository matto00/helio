// HEL-1717 task 4.8: the Create and Edit connector modals send the right request for the Advanced
// headers; Edit keeps the auth shape; a rename alone sends no config.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { AxiosError, type AxiosResponse } from "axios";
import type { ReactElement } from "react";
import { Provider } from "react-redux";

import { toastsReducer } from "../../toasts/state/toastsSlice";
import * as connectorEntityService from "../services/connectorEntityService";
import { connectorsReducer } from "../state/connectorsSlice";
import type { Connector } from "../types/connector";
import { FALLBACK_CONNECTOR_BRANDS } from "../connectorBrands";
import { CreateConnectorModal } from "./CreateConnectorModal";
import { EditConnectorModal } from "./EditConnectorModal";

jest.mock("../services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
  createConnector: jest.fn(),
  updateConnector: jest.fn(),
  deleteConnector: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));

const REST_BRAND = FALLBACK_CONNECTOR_BRANDS[0];
const createMock = jest.mocked(connectorEntityService.createConnector);
const updateMock = jest.mocked(connectorEntityService.updateConnector);

const stored: Connector = {
  id: "conn-1",
  ownerId: "u-1",
  name: "Linear",
  kind: "rest_api",
  baseUrl: "https://api.example.invalid",
  config: {
    authType: "api_key",
    apiKeyName: "X-K",
    apiKeyPlacement: "header",
    implicit: false,
    // A legacy row written through the raw API can hold a non-string entry; the form must not show it.
    defaultHeaders: { "X-A": "1", "X-N": 2 } as unknown as Record<string, string>,
  },
  createdAt: "2026-08-01T00:00:00Z",
  updatedAt: "2026-08-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
};

function renderWithStore(ui: ReactElement) {
  const store = configureStore({
    reducer: { connectors: connectorsReducer, toasts: toastsReducer },
    preloadedState: {
      connectors: { items: [stored], status: "idle" as const, error: null, deleteConflict: {} },
    },
  });
  return render(<Provider store={store}>{ui}</Provider>);
}

const dialog = () => screen.getByRole("dialog");
const openAdvanced = () => fireEvent.click(within(dialog()).getByText(/^Advanced/));
const addHeader = (name: string, value: string) => {
  fireEvent.click(within(dialog()).getByRole("button", { name: "Add header" }));
  const names = within(dialog()).getAllByLabelText("Request headers name");
  const values = within(dialog()).getAllByLabelText("Request headers value");
  fireEvent.change(names[names.length - 1], { target: { value: name } });
  fireEvent.change(values[values.length - 1], { target: { value } });
};

beforeEach(() => {
  jest.clearAllMocks();
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
    this.dispatchEvent(new Event("close"));
  });
});

describe("CreateConnectorModal Advanced headers", () => {
  function fillRequired() {
    fireEvent.change(within(dialog()).getByLabelText("Name"), { target: { value: "Linear" } });
    fireEvent.change(within(dialog()).getByLabelText("Base URL"), {
      target: { value: "https://api.example.invalid" },
    });
  }

  it("shows a collapsed Advanced section", () => {
    renderWithStore(<CreateConnectorModal brand={REST_BRAND} onClose={jest.fn()} />);
    expect(
      (within(dialog()).getByText("Advanced").closest("details") as HTMLDetailsElement).open,
    ).toBe(false);
  });

  it("sends config.defaultHeaders (trimmed, blank rows ignored) with the auth shape", async () => {
    createMock.mockResolvedValue({ ...stored, id: "conn-new" });
    renderWithStore(<CreateConnectorModal brand={REST_BRAND} onClose={jest.fn()} />);
    fillRequired();
    openAdvanced();
    addHeader("  Content-Type ", " application/json ");
    fireEvent.click(within(dialog()).getByRole("button", { name: "Add header" })); // a blank row
    fireEvent.click(within(dialog()).getByRole("button", { name: "Create connector" }));
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    expect(createMock.mock.calls[0][0]).toEqual({
      name: "Linear",
      kind: "rest_api",
      baseUrl: "https://api.example.invalid",
      config: { authType: "none", defaultHeaders: { "Content-Type": "application/json" } },
      credential: "",
    });
  });

  it("sends no defaultHeaders key when no header was entered", async () => {
    createMock.mockResolvedValue({ ...stored, id: "conn-new" });
    renderWithStore(<CreateConnectorModal brand={REST_BRAND} onClose={jest.fn()} />);
    fillRequired();
    fireEvent.click(within(dialog()).getByRole("button", { name: "Create connector" }));
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    expect(createMock.mock.calls[0][0].config).toEqual({ authType: "none" });
  });

  it("disables Create while a header row is invalid", () => {
    renderWithStore(<CreateConnectorModal brand={REST_BRAND} onClose={jest.fn()} />);
    fillRequired();
    openAdvanced();
    addHeader("Authorization", "Bearer x");
    expect(within(dialog()).getByRole("button", { name: "Create connector" })).toBeDisabled();
  });

  it("shows the server's 400 message inline", async () => {
    createMock.mockRejectedValue(
      new AxiosError("Request failed", "ERR_BAD_REQUEST", undefined, undefined, {
        status: 400,
        data: { message: "Header 'X-A' is not allowed", error: "Header 'X-A' is not allowed" },
      } as AxiosResponse),
    );
    renderWithStore(<CreateConnectorModal brand={REST_BRAND} onClose={jest.fn()} />);
    fillRequired();
    openAdvanced();
    addHeader("X-A", "v");
    fireEvent.click(within(dialog()).getByRole("button", { name: "Create connector" }));
    expect(await within(dialog()).findByText(/Header 'X-A' is not allowed/)).toBeInTheDocument();
  });
});

describe("a stale server error", () => {
  const reject400 = () =>
    new AxiosError("Request failed", "ERR_BAD_REQUEST", undefined, undefined, {
      status: 400,
      data: { message: "Header 'X-A' is not allowed", error: "Header 'X-A' is not allowed" },
    } as AxiosResponse);

  it("clears from the Create modal once the user edits a header row", async () => {
    createMock.mockRejectedValue(reject400());
    renderWithStore(<CreateConnectorModal brand={REST_BRAND} onClose={jest.fn()} />);
    fireEvent.change(within(dialog()).getByLabelText("Name"), { target: { value: "Linear" } });
    fireEvent.change(within(dialog()).getByLabelText("Base URL"), {
      target: { value: "https://api.example.invalid" },
    });
    openAdvanced();
    addHeader("X-A", "v");
    fireEvent.click(within(dialog()).getByRole("button", { name: "Create connector" }));
    expect(await within(dialog()).findByText(/Header 'X-A' is not allowed/)).toBeInTheDocument();
    fireEvent.change(within(dialog()).getByLabelText("Request headers name"), {
      target: { value: "X-B" },
    });
    expect(within(dialog()).queryByText(/Header 'X-A' is not allowed/)).not.toBeInTheDocument();
  });

  it("clears from the Edit modal once the user edits a header row", async () => {
    updateMock.mockRejectedValue(reject400());
    renderWithStore(<EditConnectorModal connector={stored} onClose={jest.fn()} />);
    openAdvanced();
    addHeader("X-A2", "v");
    fireEvent.click(within(dialog()).getByRole("button", { name: "Save changes" }));
    expect(await within(dialog()).findByText(/Header 'X-A' is not allowed/)).toBeInTheDocument();
    fireEvent.change(within(dialog()).getAllByLabelText("Request headers value")[0], {
      target: { value: "z" },
    });
    expect(within(dialog()).queryByText(/Header 'X-A' is not allowed/)).not.toBeInTheDocument();
  });
});

describe("EditConnectorModal Advanced headers", () => {
  it("shows the stored string headers (not a non-string entry) and the count on the summary", () => {
    renderWithStore(<EditConnectorModal connector={stored} onClose={jest.fn()} />);
    expect(within(dialog()).getByText("Advanced — 1 request header")).toBeInTheDocument();
    openAdvanced();
    expect(within(dialog()).getByDisplayValue("X-A")).toBeInTheDocument();
    expect(within(dialog()).queryByDisplayValue("X-N")).not.toBeInTheDocument();
  });

  it("sends no config for a rename alone", async () => {
    updateMock.mockResolvedValue({ ...stored, name: "Renamed" });
    renderWithStore(<EditConnectorModal connector={stored} onClose={jest.fn()} />);
    fireEvent.change(within(dialog()).getByLabelText("Name"), { target: { value: "Renamed" } });
    fireEvent.click(within(dialog()).getByRole("button", { name: "Save changes" }));
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(1));
    expect(updateMock).toHaveBeenCalledWith("conn-1", {
      name: "Renamed",
      baseUrl: "https://api.example.invalid",
    });
  });

  it("keeps the auth shape, drops implicit, and sends the new headers when they changed", async () => {
    updateMock.mockResolvedValue(stored);
    renderWithStore(<EditConnectorModal connector={stored} onClose={jest.fn()} />);
    openAdvanced();
    addHeader("apollo-require-preflight", "true");
    fireEvent.click(within(dialog()).getByRole("button", { name: "Save changes" }));
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(1));
    const [id, request] = updateMock.mock.calls[0];
    expect(id).toBe("conn-1");
    expect(request.config).toEqual({
      authType: "api_key",
      apiKeyName: "X-K",
      apiKeyPlacement: "header",
      defaultHeaders: { "X-A": "1", "apollo-require-preflight": "true" },
    });
  });

  it("sends defaultHeaders: {} when the list is emptied", async () => {
    updateMock.mockResolvedValue(stored);
    renderWithStore(<EditConnectorModal connector={stored} onClose={jest.fn()} />);
    openAdvanced();
    fireEvent.click(within(dialog()).getByRole("button", { name: /Remove request headers row/i }));
    fireEvent.click(within(dialog()).getByRole("button", { name: "Save changes" }));
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(1));
    expect(updateMock.mock.calls[0][1].config).toEqual({
      authType: "api_key",
      apiKeyName: "X-K",
      apiKeyPlacement: "header",
      defaultHeaders: {},
    });
  });

  it("sends no config when the headers are only reformatted (blank row, spaces)", async () => {
    updateMock.mockResolvedValue(stored);
    renderWithStore(<EditConnectorModal connector={stored} onClose={jest.fn()} />);
    openAdvanced();
    fireEvent.click(within(dialog()).getByRole("button", { name: "Add header" })); // a blank row
    fireEvent.change(within(dialog()).getByLabelText("Name"), { target: { value: "Renamed" } });
    fireEvent.click(within(dialog()).getByRole("button", { name: "Save changes" }));
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(1));
    expect(updateMock.mock.calls[0][1]).toEqual({
      name: "Renamed",
      baseUrl: "https://api.example.invalid",
    });
  });

  it("disables Save while a header row is invalid, including the api_key header name", () => {
    renderWithStore(<EditConnectorModal connector={stored} onClose={jest.fn()} />);
    openAdvanced();
    addHeader("x-k", "v");
    expect(within(dialog()).getByRole("button", { name: "Save changes" })).toBeDisabled();
  });
});
