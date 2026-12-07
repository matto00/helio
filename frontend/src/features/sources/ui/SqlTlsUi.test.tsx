// HEL-1864: the SQL TLS verification control and the insecure warning on every web surface: the create form (default on, warning when off,
// `tlsMode` ALWAYS sent so infer / connection test / create all honour it), the settings form (prefilled, warning while insecure, sends only
// `{tlsMode}`, no re-read confirmation) and the detail panel (warning with the settings form CLOSED, absent for a verify source).

import { readFileSync } from "fs";
import { resolve } from "path";

import { fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { SQL_TLS_WARNING } from "../sqlTlsWarning";
import { inferSqlSource, testConnection } from "../services/dataSourceService";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import type { DataSource, SqlSource } from "../types/dataSource";
import { EditSourceSettings } from "./EditSourceSettings";
import { SourceDetailPanel } from "./SourceDetailPanel";
import { SqlTab } from "./forms/SqlTab";

jest.mock("../services/sourceConfigEditService", () => ({ patchSourceConfig: jest.fn() }));
jest.mock("../../connectors/services/connectorEntityService", () => ({
  fetchConnectors: jest.fn().mockResolvedValue([]),
}));
jest.mock("../services/dataSourceService", () => ({
  ...jest.requireActual("../services/dataSourceService"),
  inferSqlSource: jest.fn(),
  testConnection: jest.fn(),
  fetchSources: jest.fn().mockResolvedValue([]),
  fetchSourceReferences: jest.fn().mockResolvedValue([]),
  fetchCsvPreview: jest.fn(),
  fetchRestPreview: jest.fn(),
  refreshSource: jest.fn(),
  deleteSource: jest.fn(),
  updateSource: jest.fn(),
}));

const patchMock = jest.mocked(patchSourceConfig);
const inferMock = jest.mocked(inferSqlSource);
const testMock = jest.mocked(testConnection);

function sqlSource(tlsMode?: "verify" | "insecure"): SqlSource {
  return {
    id: "src-tls",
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
      ...(tlsMode ? { tlsMode } : {}),
    },
  } as unknown as SqlSource;
}

const TOGGLE = "Verify TLS certificate (recommended)";

describe("the warning text", () => {
  it("is the seam fixture's sentence, the one helio-mcp pins too", () => {
    const fixture = JSON.parse(
      readFileSync(
        resolve(__dirname, "../../../../../shared-test-fixtures/sql-tls/warning.json"),
        "utf8",
      ),
    ) as { warning: string };
    expect(SQL_TLS_WARNING).toBe(fixture.warning);
  });
});

describe("SqlTab TLS control", () => {
  beforeEach(() => {
    jest.clearAllMocks();
  });

  it("is on by default with no warning, and turning it off shows the warning", () => {
    renderWithStore(<SqlTab name="n" onSave={jest.fn()} isSaving={false} />);
    expect(screen.getByRole("switch", { name: TOGGLE })).toBeChecked();
    expect(screen.queryByText(SQL_TLS_WARNING)).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("switch", { name: TOGGLE }));
    expect(screen.getByText(SQL_TLS_WARNING)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("switch", { name: TOGGLE }));
    expect(screen.queryByText(SQL_TLS_WARNING)).not.toBeInTheDocument();
  });

  it("always sends tlsMode: infer and the connection test carry it, verify then insecure", async () => {
    inferMock.mockResolvedValue([]);
    testMock.mockResolvedValue({ ok: true, error: null });
    renderWithStore(<SqlTab name="n" onSave={jest.fn()} isSaving={false} />);

    fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));
    await waitFor(() => expect(inferMock).toHaveBeenCalledTimes(1));
    expect(inferMock.mock.calls[0][0]).toMatchObject({ tlsMode: "verify" });

    fireEvent.click(screen.getByRole("switch", { name: TOGGLE }));
    fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));
    await waitFor(() => expect(inferMock).toHaveBeenCalledTimes(2));
    expect(inferMock.mock.calls[1][0]).toMatchObject({ tlsMode: "insecure" });

    fireEvent.click(screen.getByRole("button", { name: /test connection/i }));
    await waitFor(() => expect(testMock).toHaveBeenCalled());
    expect(testMock.mock.calls[0][1]).toMatchObject({ tlsMode: "insecure" });
  });

  it("passes tlsMode to onSave (create)", async () => {
    inferMock.mockResolvedValue([]);
    const onSave = jest.fn();
    renderWithStore(<SqlTab name="n" onSave={onSave} isSaving={false} />);
    fireEvent.click(screen.getByRole("switch", { name: TOGGLE }));
    fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Create source" })).toBeEnabled(),
    );
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(onSave.mock.calls[0][1]).toMatchObject({ tlsMode: "insecure" });
  });
});

describe("EditSourceSettings TLS control", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    patchMock.mockReset();
    patchMock.mockResolvedValue({ source: sqlSource("verify") as DataSource });
  });

  const open = (source: SqlSource) =>
    renderWithStore(<EditSourceSettings source={source} onClose={jest.fn()} />, {
      sources: { items: [source as DataSource], references: {}, referencesStatus: "succeeded" },
    });

  it("prefills a source with no stored tlsMode as verify, with no warning", () => {
    open(sqlSource());
    expect(screen.getByRole("switch", { name: TOGGLE })).toBeChecked();
    expect(screen.queryByText(SQL_TLS_WARNING)).not.toBeInTheDocument();
  });

  it("shows the warning for an insecure source and sends only {tlsMode} when verification is turned on, with no confirmation", async () => {
    open(sqlSource("insecure"));
    expect(screen.getByRole("switch", { name: TOGGLE })).not.toBeChecked();
    expect(screen.getByText(SQL_TLS_WARNING)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("switch", { name: TOGGLE }));
    expect(screen.queryByText(SQL_TLS_WARNING)).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Save settings" }));
    await waitFor(() => expect(patchMock).toHaveBeenCalledWith("src-tls", { tlsMode: "verify" }));
    expect(screen.queryByText(/re-detect/i)).not.toBeInTheDocument();
  });
});

describe("SourceDetailPanel TLS warning", () => {
  it("shows the warning for an insecure SQL source with the settings form closed", () => {
    renderWithStore(<SourceDetailPanel source={sqlSource("insecure") as DataSource} />);
    expect(screen.queryByRole("button", { name: "Save settings" })).not.toBeInTheDocument();
    expect(screen.getByText(SQL_TLS_WARNING)).toBeInTheDocument();
  });

  it("shows no warning for a verify source or one with no stored tlsMode", () => {
    for (const source of [sqlSource("verify"), sqlSource()]) {
      const { unmount } = renderWithStore(<SourceDetailPanel source={source as DataSource} />);
      expect(screen.queryByText(SQL_TLS_WARNING)).not.toBeInTheDocument();
      unmount();
    }
  });
});
