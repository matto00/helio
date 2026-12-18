// HEL-1899: pagination reaches the infer and create requests exactly as configured, and an invalid
// config sends neither.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import {
  createRestSource as createRestSourceRequest,
  inferFromJson as inferFromJsonRequest,
} from "../services/dataSourceService";
import { renderWithStore } from "../../../test/renderWithStore";
import { AddSourceModal } from "./AddSourceModal";

jest.mock("../../connectors/services/connectorEntityService", () => ({
  fetchConnectors: jest.fn().mockResolvedValue([
    {
      id: "connector-1",
      ownerId: "user-1",
      name: "Test API",
      kind: "rest_api",
      baseUrl: "https://api.example.com",
      config: { authType: "none" },
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      dependentCount: 0,
      pending: false,
    },
  ]),
  createConnector: jest.fn(),
  updateConnector: jest.fn(),
  deleteConnector: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));
jest.mock("../services/connectorService", () => ({
  listConnectorBrands: jest.fn().mockResolvedValue([
    {
      id: "rest_api",
      displayName: "REST API",
      kind: "rest_api",
      transport: "http",
      authTypes: ["none", "bearer", "api_key"],
      icon: { type: "generic", key: "globe" },
    },
  ]),
}));
jest.mock("../services/dataSourceService", () => ({
  fetchSources: jest.fn().mockResolvedValue([]),
  createRestSource: jest.fn(),
  inferFromJson: jest.fn(),
  testConnection: jest.fn(),
}));

const createRestSourceMock = jest.mocked(createRestSourceRequest);
const inferFromJsonMock = jest.mocked(inferFromJsonRequest);

async function openConfigured() {
  renderWithStore(<AddSourceModal onClose={jest.fn()} />);
  fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
  fireEvent.click(await screen.findByRole("option", { name: /test api/i }));
  await waitFor(() => expect(screen.getByLabelText("Endpoint path")).toBeEnabled());
  fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Paged" } });
  fireEvent.change(screen.getByLabelText("Endpoint path"), { target: { value: "/v1/x" } });
}

async function chooseStyle(label: string) {
  fireEvent.click(screen.getByRole("combobox", { name: "Pagination style" }));
  fireEvent.click(await screen.findByRole("option", { name: label }));
}

describe("AddSourceModal REST pagination (HEL-1899)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
      this.dispatchEvent(new Event("close"));
    });
    inferFromJsonMock.mockResolvedValue([]);
    createRestSourceMock.mockResolvedValue({
      source: {
        id: "ds-1",
        name: "Paged",
        type: "rest_api",
        createdAt: "2026-01-01T00:00:00Z",
        updatedAt: "2026-01-01T00:00:00Z",
        inferredSchema: [],
        config: {},
      },
      fetchError: null,
    });
  });

  it("sends the configured pagination on infer and on create", async () => {
    await openConfigured();
    await chooseStyle("Cursor");
    fireEvent.change(screen.getByLabelText("Cursor path"), { target: { value: "meta.next" } });
    fireEvent.change(screen.getByLabelText("Cursor parameter"), { target: { value: "after" } });
    fireEvent.click(screen.getByRole("button", { name: /preview schema/i }));
    await waitFor(() => expect(inferFromJsonMock).toHaveBeenCalled());
    const expected = { style: "cursor", cursorPath: "meta.next", cursorParam: "after" };
    expect(inferFromJsonMock.mock.calls[0][0].pagination).toStrictEqual(expected);

    fireEvent.click(await screen.findByRole("button", { name: /create source/i }));
    await waitFor(() => expect(createRestSourceMock).toHaveBeenCalled());
    expect(createRestSourceMock.mock.calls[0][1].pagination).toStrictEqual(expected);
  });

  it("sends no pagination key when never chosen, or chosen and cleared", async () => {
    await openConfigured();
    await chooseStyle("Offset and limit");
    fireEvent.change(screen.getByLabelText("Limit"), { target: { value: "50" } });
    await chooseStyle("None");
    fireEvent.click(screen.getByRole("button", { name: /preview schema/i }));
    await waitFor(() => expect(inferFromJsonMock).toHaveBeenCalled());
    expect(inferFromJsonMock.mock.calls[0][0]).not.toHaveProperty("pagination");
    fireEvent.click(await screen.findByRole("button", { name: /create source/i }));
    await waitFor(() => expect(createRestSourceMock).toHaveBeenCalled());
    expect(createRestSourceMock.mock.calls[0][1]).not.toHaveProperty("pagination");
  });

  it("an invalid config sends no infer request and flags the field", async () => {
    await openConfigured();
    await chooseStyle("Offset and limit");
    fireEvent.change(screen.getByLabelText("Limit"), { target: { value: "10001" } });
    fireEvent.click(screen.getByRole("button", { name: /preview schema/i }));
    await waitFor(() =>
      expect(screen.getByLabelText("Limit")).toHaveAttribute("aria-invalid", "true"),
    );
    expect(inferFromJsonMock).not.toHaveBeenCalled();
    expect(screen.queryByRole("button", { name: /create source/i })).not.toBeInTheDocument();
  });

  it("a failed preview moves focus to the first invalid pagination field", async () => {
    await openConfigured();
    await chooseStyle("Offset and limit");
    fireEvent.change(screen.getByLabelText("Max requests"), { target: { value: "101" } });
    fireEvent.click(screen.getByRole("button", { name: /preview schema/i }));
    // Limit is required and empty, so it is the first invalid field (before max requests).
    await waitFor(() => expect(screen.getByLabelText("Limit", { exact: true })).toHaveFocus());
    fireEvent.change(screen.getByLabelText("Limit", { exact: true }), { target: { value: "50" } });
    fireEvent.click(screen.getByRole("button", { name: /preview schema/i }));
    await waitFor(() => expect(screen.getByLabelText("Max requests")).toHaveFocus());
    expect(inferFromJsonMock).not.toHaveBeenCalled();
  });

  it.each([
    ["maxRequests", "Offset and limit", "Max requests"],
    ["startPage", "Page number", "Start page"],
    ["pageSize", "Page number", "Page size"],
    ["limit", "Offset and limit", "Limit"],
  ])(
    "malformed integer text in %s is an error, never silently dropped",
    async (_f, style, label) => {
      await openConfigured();
      await chooseStyle(style);
      if (label !== "Limit") {
        if (style === "Offset and limit") {
          fireEvent.change(screen.getByLabelText("Limit", { exact: true }), {
            target: { value: "50" },
          });
        }
      }
      // A `type="number"` input would sanitize "5-" to "" and so hide it from validation.
      fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value: "5-" } });
      fireEvent.click(screen.getByRole("button", { name: /preview schema/i }));
      await waitFor(() =>
        expect(screen.getByLabelText(label, { exact: true })).toHaveAttribute(
          "aria-invalid",
          "true",
        ),
      );
      expect(screen.getByLabelText(label, { exact: true })).toHaveFocus();
      expect(inferFromJsonMock).not.toHaveBeenCalled();
    },
  );
});
