// HEL-1907: the edit-settings form on the source detail panel, through the real hook, shared controls and store. Only the
// network is mocked, so what is asserted is the PATCH the form really sends.

import { AxiosError, type AxiosResponse } from "axios";
import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { fetchConnectors as fetchConnectorsRequest } from "../../connectors/services/connectorEntityService";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import type {
  DataSource,
  RestSource,
  SourceReferenceSummary,
  SqlSource,
} from "../types/dataSource";
import { EditSourceSettings } from "./EditSourceSettings";
import { SourceDetailPanel } from "./SourceDetailPanel";

jest.mock("../services/sourceConfigEditService", () => ({ patchSourceConfig: jest.fn() }));
jest.mock("../../connectors/services/connectorEntityService", () => ({
  fetchConnectors: jest.fn().mockResolvedValue([]),
}));
jest.mock("../services/dataSourceService", () => ({
  fetchSources: jest.fn().mockResolvedValue([]),
  fetchSourceReferences: jest.fn().mockResolvedValue([]),
  fetchCsvPreview: jest.fn(),
  fetchRestPreview: jest.fn(),
  refreshSource: jest.fn(),
  deleteSource: jest.fn(),
  updateSource: jest.fn(),
}));

const patchMock = jest.mocked(patchSourceConfig);

const restSource = {
  id: "src-1",
  name: "Orders API",
  type: "rest_api",
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  inferredSchema: [],
  config: {
    connectorId: "conn-1",
    endpoint: "/rows",
    method: "GET",
    headers: { "X-A": "1" },
    parameters: { unused: "x" },
    rateLimit: { maxRetries: 2 },
    rowCap: 2000,
    maxResponseBytes: 1048576,
  },
} as unknown as RestSource;

const sqlSource = {
  id: "src-2",
  name: "Warehouse",
  type: "sql",
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  inferredSchema: [],
  config: {
    dialect: "postgresql",
    host: "db.internal",
    port: 5432,
    database: "d",
    user: "u",
    password: "***",
    query: "SELECT 1",
    rowCap: 2500,
  },
} as unknown as SqlSource;

function references(sourceId: string, pipelines: number): Record<string, SourceReferenceSummary> {
  return {
    [sourceId]: {
      sourceId,
      pipelines: Array.from({ length: pipelines }, (_, i) => ({
        id: `p${i}`,
        name: `Pipeline ${i}`,
        references: ["root"],
      })),
      panels: [],
      hiddenPipelineCount: 0,
      hiddenPanelCount: 0,
    },
  };
}

// HEL-2227: the form waits for the connector list (to tell a Sheets source from plain REST), so these tests render with it loaded;
// the two connector-label tests below pass "idle" to exercise the load itself.
function open(source: RestSource | SqlSource, pipelines = 0, connectorsStatus = "succeeded") {
  return renderWithStore(<EditSourceSettings source={source} onClose={jest.fn()} />, {
    sources: {
      items: [source as DataSource],
      references: references(source.id, pipelines),
      referencesStatus: "succeeded",
    },
    connectors: { items: [], status: connectorsStatus, error: null, deleteConflict: {} },
  } as never);
}

const type = (label: string, value: string) =>
  fireEvent.change(screen.getByRole("textbox", { name: label }), { target: { value } });
const save = () => fireEvent.click(screen.getByRole("button", { name: "Save settings" }));

describe("EditSourceSettings (REST)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    patchMock.mockReset();
    patchMock.mockResolvedValue({ source: restSource as DataSource });
  });

  it("prefills every control from the stored config, limits included, with the connector read-only", () => {
    open(restSource);
    expect(screen.getByRole("textbox", { name: "Endpoint path" })).toHaveValue("/rows");
    expect(screen.getByRole("textbox", { name: "Row cap" })).toHaveValue("2000");
    expect(screen.getByRole("textbox", { name: "Max response bytes" })).toHaveValue("1048576");
    expect(screen.getByRole("textbox", { name: "Max retries" })).toHaveValue("2");
    expect(screen.getByText("conn-1")).toBeInTheDocument();
    expect(screen.queryByRole("textbox", { name: /connector/i })).not.toBeInTheDocument();
  });

  it("sends no request and shows no confirmation for an untouched save", () => {
    open(restSource, 2);
    save();
    expect(patchMock).not.toHaveBeenCalled();
    expect(screen.queryByText(/re-detect/i)).not.toBeInTheDocument();
  });

  it("sends only the row cap, with no confirmation, for a tuning-only save on a used source", async () => {
    open(restSource, 2);
    type("Row cap", "5000");
    save();
    await waitFor(() => expect(patchMock).toHaveBeenCalledWith("src-1", { rowCap: 5000 }));
    expect(screen.queryByText(/re-detect/i)).not.toBeInTheDocument();
  });

  it("sends only the endpoint for an endpoint edit, after confirming with the pipeline count", async () => {
    open(restSource, 2);
    type("Endpoint path", "/v2");
    save();
    expect(patchMock).not.toHaveBeenCalled();
    expect(screen.getByText(/2 pipelines/i)).toBeInTheDocument();
    expect(screen.getByText(/column types/i)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Save and re-read" }));
    await waitFor(() => expect(patchMock).toHaveBeenCalledWith("src-1", { endpoint: "/v2" }));
  });

  it("confirms a shaping save of an unused source too, without naming a count, and cancel sends nothing", () => {
    open(restSource, 0);
    type("Endpoint path", "/v2");
    save();
    expect(screen.getByText(/re-detect/i)).toBeInTheDocument();
    expect(screen.queryByText(/pipelines/i)).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Back to editing" }));
    expect(patchMock).not.toHaveBeenCalled();
  });

  it("sends a cleared row cap as null", async () => {
    open(restSource);
    type("Row cap", "");
    save();
    await waitFor(() => expect(patchMock).toHaveBeenCalledWith("src-1", { rowCap: null }));
  });

  it("flags an invalid integer on the field and sends nothing", () => {
    open(restSource);
    type("Row cap", "12x");
    save();
    expect(screen.getByText(/whole number/i)).toBeInTheDocument();
    expect(patchMock).not.toHaveBeenCalled();
  });

  it("shows the fetch error of a saved edit", async () => {
    patchMock.mockResolvedValueOnce({ source: restSource as DataSource, fetchError: "HTTP 500" });
    open(restSource);
    type("Row cap", "3000");
    save();
    expect(await screen.findByText(/HTTP 500/)).toBeInTheDocument();
  });

  it("treats a saved edit as the new baseline: a later tuning save sends only its own key, with no re-read confirm", async () => {
    const saved = {
      ...restSource,
      config: { ...(restSource.config as object), endpoint: "/v2" },
    } as unknown as DataSource;
    patchMock.mockResolvedValueOnce({ source: saved, fetchError: "HTTP 500" });
    open(restSource, 2);
    type("Endpoint path", "/v2");
    save();
    fireEvent.click(screen.getByRole("button", { name: "Save and re-read" }));
    expect(await screen.findByText(/HTTP 500/)).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "Endpoint path" })).toHaveValue("/v2");

    patchMock.mockResolvedValueOnce({ source: saved });
    type("Row cap", "2500");
    save();
    expect(screen.queryByText(/re-detect/i)).not.toBeInTheDocument();
    await waitFor(() => expect(patchMock).toHaveBeenLastCalledWith("src-1", { rowCap: 2500 }));
    expect(patchMock).toHaveBeenCalledTimes(2);
  });

  it("shows the connector as name (kind) once the list resolves, and the id while it loads or when it is not found", async () => {
    jest
      .mocked(fetchConnectorsRequest)
      .mockResolvedValueOnce([
        { id: "conn-1", name: "Orders host", kind: "rest_api", config: { authType: "none" } },
      ] as never);
    open(restSource, 0, "idle");
    expect(screen.getByText("conn-1")).toBeInTheDocument();
    expect(await screen.findByText("Orders host (rest_api)")).toBeInTheDocument();
    expect(screen.queryByText("conn-1")).not.toBeInTheDocument();
  });

  it("keeps the connector id when the connector is not in the list", async () => {
    jest
      .mocked(fetchConnectorsRequest)
      .mockResolvedValueOnce([
        { id: "other", name: "Other", kind: "rest_api", config: { authType: "none" } },
      ] as never);
    open(restSource, 0, "idle");
    await waitFor(() => expect(fetchConnectorsRequest).toHaveBeenCalled());
    expect(screen.getByText("conn-1")).toBeInTheDocument();
    expect(screen.queryByText(/Other/)).not.toBeInTheDocument();
  });

  it("retires the saved-but-unread notice once the form is touched again", async () => {
    patchMock.mockResolvedValueOnce({ source: restSource as DataSource, fetchError: "HTTP 500" });
    open(restSource);
    type("Row cap", "3000");
    save();
    expect(await screen.findByText(/HTTP 500/)).toBeInTheDocument();
    type("Row cap", "3100");
    expect(screen.queryByText(/HTTP 500/)).not.toBeInTheDocument();
  });

  it("shows a 400 message on the form", async () => {
    const response = { status: 400, data: { message: "rowCap must be between 1 and 25000" } };
    patchMock.mockRejectedValueOnce(
      new AxiosError("bad", "ERR_BAD_REQUEST", undefined, undefined, response as AxiosResponse),
    );
    open(restSource);
    type("Row cap", "30000");
    save();
    expect(await screen.findByText("rowCap must be between 1 and 25000")).toBeInTheDocument();
  });
});

describe("EditSourceSettings (SQL)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    patchMock.mockReset();
    patchMock.mockResolvedValue({ source: sqlSource as DataSource });
  });

  it("edits only the query and row cap, with the connection fields shown read-only", async () => {
    open(sqlSource, 1);
    expect(screen.getByText("db.internal")).toBeInTheDocument();
    expect(
      screen.queryByRole("textbox", { name: /host|password|database/i }),
    ).not.toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "Row cap" })).toHaveValue("2500");
    fireEvent.change(screen.getByRole("textbox", { name: "Query" }), {
      target: { value: "SELECT 2" },
    });
    save();
    fireEvent.click(screen.getByRole("button", { name: "Save and re-read" }));
    await waitFor(() => expect(patchMock).toHaveBeenCalledWith("src-2", { query: "SELECT 2" }));
  });
});

describe("SourceDetailPanel entry point", () => {
  it("offers Edit settings for a REST and a SQL source, and opens the form", () => {
    for (const source of [restSource, sqlSource]) {
      const { unmount } = renderWithStore(<SourceDetailPanel source={source as DataSource} />);
      fireEvent.click(screen.getByRole("button", { name: "Edit settings" }));
      expect(screen.getByRole("button", { name: "Save settings" })).toBeInTheDocument();
      unmount();
    }
  });

  // A form of these kinds does not follow the stored values, so one left open by the save would still hold the old query.
  it("leaves no SQL form with the old query open when a save ends after the form was opened again", async () => {
    let answer: (result: { source: DataSource }) => void = () => {};
    patchMock.mockReset();
    patchMock.mockReturnValue(new Promise((resolve) => (answer = resolve)));
    renderWithStore(<SourceDetailPanel source={sqlSource as DataSource} />);
    const toggle = () => fireEvent.click(screen.getByRole("button", { name: "Edit settings" }));
    toggle();
    type("Query", "SELECT 9");
    save();
    fireEvent.click(screen.getByRole("button", { name: "Save and re-read" }));
    toggle();
    toggle();
    await act(async () => answer({ source: sqlSource as DataSource }));
    expect(screen.queryByRole("region", { name: "Edit settings" })).not.toBeInTheDocument();
  });

  it("offers no Edit settings for a CSV source", () => {
    const csv = { ...restSource, type: "csv", config: { path: "x.csv" } } as unknown as DataSource;
    renderWithStore(<SourceDetailPanel source={csv} />);
    expect(screen.queryByRole("button", { name: "Edit settings" })).not.toBeInTheDocument();
  });
});
