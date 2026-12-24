// HEL-2225: a create response's `rowCapNotice` (schemas/sources/create-source-response.schema.json) reaches the creator from the
// REST and BigQuery Add source forms as a warning toast that stays until dismissed. The ordinary "created" toast still appears.

import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { setAuth } from "../../auth/state/authSlice";
import { sheetsOnUser } from "../../../test/sheetsOn";
import {
  createBigQuerySource as createBigQuerySourceRequest,
  createRestSource as createRestSourceRequest,
  fetchSources as fetchSourcesRequest,
  inferBigQuerySource as inferBigQuerySourceRequest,
  inferFromJson as inferFromJsonRequest,
} from "../services/dataSourceService";
import { fetchConnectors as fetchConnectorsRequest } from "../../connectors/services/connectorEntityService";
import { renderWithStore } from "../../../test/renderWithStore";
import { AddSourceModal } from "./AddSourceModal";

jest.mock("../../connectors/services/connectorEntityService", () =>
  require("../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../services/connectorService", () =>
  require("../test/AddSourceModalMockFactories").connectorServiceMock(),
);
jest.mock("../services/dataSourceService", () =>
  require("../test/AddSourceModalMockFactories").dataSourceServiceMock(),
);

const createRestSourceMock = jest.mocked(createRestSourceRequest);
const createBigQuerySourceMock = jest.mocked(createBigQuerySourceRequest);
const inferBigQuerySourceMock = jest.mocked(inferBigQuerySourceRequest);
const inferFromJsonMock = jest.mocked(inferFromJsonRequest);
const fetchConnectorsMock = jest.mocked(fetchConnectorsRequest);

const NOTICE =
  "This source holds 2,500 rows, but a run reads at most 1,000. The rows past the limit are not read.";
const KEY = '{"type":"service_account","client_email":"x@p.iam.gserviceaccount.com"}';

function source(id: string, name: string, type: "rest_api" | "bigquery") {
  return {
    id,
    name,
    type,
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
    inferredSchema: [],
  };
}

function stubDialog() {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
    this.dispatchEvent(new Event("close"));
  });
}

async function createRest() {
  const onClose = jest.fn();
  const { store } = renderWithStore(<AddSourceModal onClose={onClose} />, undefined, "/", {
    withToastListeners: true,
  });
  fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
  fireEvent.click(await screen.findByRole("option", { name: /test api/i }));
  await waitFor(() => expect(screen.getByLabelText("Endpoint path")).toBeEnabled());
  fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Sales API" } });
  fireEvent.change(screen.getByLabelText("Endpoint path"), { target: { value: "/v1/accounts" } });
  fireEvent.click(screen.getByRole("button", { name: /preview schema/i }));
  await waitFor(() => expect(inferFromJsonMock).toHaveBeenCalled());
  fireEvent.click(await screen.findByRole("button", { name: /create source/i }));
  await waitFor(() => expect(onClose).toHaveBeenCalled());
  return store;
}

async function createBigQuery() {
  const onClose = jest.fn();
  const { store } = renderWithStore(<AddSourceModal onClose={onClose} />, undefined, "/", {
    withToastListeners: true,
  });
  // HEL-2252 set-up: a user the BigQuery flag is on for.
  act(() => {
    store.dispatch(setAuth({ user: sheetsOnUser({ features: { bigquerySource: true } }) }));
  });
  fireEvent.click(await screen.findByRole("radio", { name: "Google BigQuery" }));
  fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Events" } });
  fireEvent.change(screen.getByLabelText("Project ID"), { target: { value: "my-proj" } });
  fireEvent.change(screen.getByLabelText("Service account key (JSON)"), { target: { value: KEY } });
  fireEvent.change(screen.getByLabelText("Dataset"), { target: { value: "d" } });
  fireEvent.change(screen.getByLabelText("Table"), { target: { value: "t" } });
  fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));
  await screen.findByText(/1 field/);
  fireEvent.click(screen.getByRole("button", { name: "Create source" }));
  await waitFor(() => expect(onClose).toHaveBeenCalled());
  return store;
}

beforeEach(() => {
  jest.clearAllMocks();
  stubDialog();
  fetchConnectorsMock.mockResolvedValue([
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
  ]);
  inferFromJsonMock.mockResolvedValue([]);
  inferBigQuerySourceMock.mockResolvedValue([
    { name: "id", dataType: "integer", nullable: false },
  ] as never);
});

describe("AddSourceModal create over the row cap (HEL-2225)", () => {
  it("REST: shows the rowCapNotice verbatim as a warning that stays, beside the created toast", async () => {
    createRestSourceMock.mockResolvedValue({
      source: source("ds-rest-1", "Sales API", "rest_api"),
      rowCapNotice: NOTICE,
    } as never);
    const store = await createRest();
    const toasts = store.getState().toasts.items;
    expect(toasts).toContainEqual(
      expect.objectContaining({ variant: "success", message: 'Data source "Sales API" created.' }),
    );
    expect(toasts).toContainEqual(
      expect.objectContaining({ variant: "warning", message: NOTICE, duration: 0 }),
    );
  });

  it("REST: a create with no rowCapNotice pushes only the created toast", async () => {
    createRestSourceMock.mockResolvedValue({
      source: source("ds-rest-1", "Sales API", "rest_api"),
      fetchError: null,
    } as never);
    const store = await createRest();
    const toasts = store.getState().toasts.items;
    expect(toasts).toHaveLength(1);
    expect(toasts[0]).toMatchObject({ variant: "success" });
  });

  it("BigQuery: shows the rowCapNotice verbatim as a warning that stays, beside the created toast", async () => {
    createBigQuerySourceMock.mockResolvedValue({
      source: source("ds-bq-1", "Events", "bigquery"),
      fetchError: null,
      rowCapNotice: NOTICE,
    } as never);
    const store = await createBigQuery();
    await waitFor(() =>
      expect(store.getState().toasts.items).toContainEqual(
        expect.objectContaining({ variant: "warning", message: NOTICE, duration: 0 }),
      ),
    );
    expect(store.getState().toasts.items).toContainEqual(
      expect.objectContaining({ variant: "success" }),
    );
  });

  it("BigQuery: the stored source never carries the advisory", async () => {
    // Keep the refetch pending, so it cannot replace the list the create just wrote to.
    jest.mocked(fetchSourcesRequest).mockReturnValue(new Promise(() => {}));
    createBigQuerySourceMock.mockResolvedValue({
      source: source("ds-bq-1", "Events", "bigquery"),
      fetchError: null,
      rowCapNotice: NOTICE,
    } as never);
    const store = await createBigQuery();
    const items: Array<{ id: string }> = store.getState().sources.items;
    const stored = items.find((s) => s.id === "ds-bq-1");
    expect(stored).toBeDefined();
    expect(JSON.stringify(stored)).not.toContain("rowCapNotice");
  });

  it("BigQuery: a create with no rowCapNotice pushes only the created toast", async () => {
    createBigQuerySourceMock.mockResolvedValue({
      source: source("ds-bq-1", "Events", "bigquery"),
      fetchError: null,
    } as never);
    const store = await createBigQuery();
    await waitFor(() => expect(store.getState().toasts.items).toHaveLength(1));
    expect(store.getState().toasts.items[0]).toMatchObject({ variant: "success" });
  });
});
