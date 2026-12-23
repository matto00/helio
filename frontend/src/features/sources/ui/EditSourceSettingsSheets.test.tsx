// HEL-2227: the edit-settings form of a Google Sheets source edits its parameters (Spreadsheet, Tab, Range), never the derived request,
// because the server derives the request from them and refuses an edit of a derived key. Only the network is mocked.

import { AxiosError, type AxiosResponse } from "axios";
import { fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import type { DataSource, RestSource, SqlSource } from "../types/dataSource";
import { EditSourceSettings } from "./EditSourceSettings";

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

const sheetsSource = {
  id: "src-sheets",
  name: "Sales sheet",
  type: "rest_api",
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  inferredSchema: [],
  config: {
    connectorId: "conn-sheets",
    endpoint: "/spreadsheets/abc123/values/'Tab'!A1:B3",
    method: "GET",
    rootSelector: "values",
    rowShape: "header_row",
    parameters: { spreadsheetId: "abc123", tab: "Tab", range: "A1:B3" },
    rowCap: 2000,
  },
} as unknown as RestSource;

const sqlSource = {
  id: "src-sql",
  name: "Warehouse",
  type: "sql",
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  inferredSchema: [],
  config: {
    dialect: "postgresql",
    host: "h",
    port: 5432,
    database: "d",
    user: "u",
    query: "SELECT 1",
  },
} as unknown as SqlSource;

// No `brand` on purpose: Sheets is recognised by the connector's config (oauth2 + google_sheets), as the server does.
const sheetsConnector = {
  id: "conn-sheets",
  name: "Sheets",
  kind: "rest_api",
  config: { authType: "oauth2", oauthProvider: "google_sheets" },
};
const otherOauthConnector = {
  id: "conn-sheets",
  name: "Other",
  kind: "rest_api",
  config: { authType: "oauth2", oauthProvider: "someone_else" },
};

function open(
  source: RestSource | SqlSource,
  connectors: { items: unknown[]; status: "idle" | "loading" | "succeeded" | "failed" },
) {
  return renderWithStore(<EditSourceSettings source={source} onClose={jest.fn()} />, {
    sources: { items: [source as DataSource], references: {}, referencesStatus: "succeeded" },
    connectors: { ...connectors, error: null, deleteConflict: {} },
  } as never);
}

const loaded = { items: [sheetsConnector], status: "succeeded" as const };
const type = (label: string, value: string) =>
  fireEvent.change(screen.getByRole("textbox", { name: label }), { target: { value } });
const save = () => fireEvent.click(screen.getByRole("button", { name: "Save settings" }));

describe("EditSourceSettings (Google Sheets source)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    patchMock.mockReset();
    patchMock.mockResolvedValue({ source: sheetsSource as DataSource });
  });

  it("shows Spreadsheet, Tab and Range and none of the derived request controls", () => {
    open(sheetsSource, loaded);
    expect(screen.getByRole("textbox", { name: "Spreadsheet" })).toHaveValue("abc123");
    expect(screen.getByRole("textbox", { name: "Tab" })).toHaveValue("Tab");
    expect(screen.getByRole("textbox", { name: "Range" })).toHaveValue("A1:B3");
    expect(screen.getByRole("textbox", { name: "Row cap" })).toHaveValue("2000");
    for (const name of ["Endpoint path", "JSON path", "Content type"])
      expect(screen.queryByRole("textbox", { name })).not.toBeInTheDocument();
    expect(screen.queryByRole("combobox", { name: "Method" })).not.toBeInTheDocument();
    expect(screen.queryByText("Query params")).not.toBeInTheDocument();
    expect(screen.queryByText("Headers")).not.toBeInTheDocument();
  });

  it("sends parameters as the whole stored map with range replaced, after the re-detect confirmation", async () => {
    open(sheetsSource, loaded);
    type("Range", "C1:D9");
    save();
    expect(patchMock).not.toHaveBeenCalled();
    expect(screen.getByText(/re-detect/i)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Save and re-read" }));
    await waitFor(() =>
      expect(patchMock).toHaveBeenCalledWith("src-sheets", {
        parameters: { spreadsheetId: "abc123", tab: "Tab", range: "C1:D9" },
      }),
    );
  });

  it("accepts a Google Sheets URL in Spreadsheet and sends the parsed id", async () => {
    open(sheetsSource, loaded);
    type("Spreadsheet", "https://docs.google.com/spreadsheets/d/zzz999/edit#gid=0");
    save();
    fireEvent.click(screen.getByRole("button", { name: "Save and re-read" }));
    await waitFor(() =>
      expect(patchMock).toHaveBeenCalledWith("src-sheets", {
        parameters: { spreadsheetId: "zzz999", tab: "Tab", range: "A1:B3" },
      }),
    );
  });

  it("flags an unparseable Spreadsheet on the field and sends nothing", () => {
    open(sheetsSource, loaded);
    type("Spreadsheet", "not a sheet!");
    save();
    expect(screen.getByText("Enter a spreadsheet ID or a Google Sheets URL")).toBeInTheDocument();
    expect(patchMock).not.toHaveBeenCalled();
  });

  it("GUARD (green today): sends nothing for an untouched save", () => {
    open(sheetsSource, loaded);
    save();
    expect(patchMock).not.toHaveBeenCalled();
  });

  it("GUARD (green today): shows a 400 and a 403 server message in the error slot", async () => {
    for (const [status, message] of [
      [400, "spreadsheetId is required"],
      [403, "Google Sheets is not available for your account"],
    ] as const) {
      patchMock.mockRejectedValueOnce(
        new AxiosError("bad", "ERR", undefined, undefined, {
          status,
          data: { message },
        } as AxiosResponse),
      );
      const { unmount } = open(sheetsSource, loaded);
      type("Row cap", "3000");
      save();
      expect(await screen.findByText(message)).toBeInTheDocument();
      unmount();
    }
  });

  it("GUARD (green today, fails if detection is loosened): recognises Sheets by the connector config, not the brand: an oauth2 connector of another provider keeps the REST controls", () => {
    open(sheetsSource, { items: [otherOauthConnector], status: "succeeded" });
    expect(screen.getByRole("textbox", { name: "Endpoint path" })).toBeInTheDocument();
    expect(screen.queryByRole("textbox", { name: "Spreadsheet" })).not.toBeInTheDocument();
  });

  it("shows a loading state with no request controls and Save disabled while the connectors load", () => {
    for (const status of ["idle", "loading"] as const) {
      const { unmount } = open(sheetsSource, { items: [], status });
      expect(screen.queryByRole("textbox", { name: "Endpoint path" })).not.toBeInTheDocument();
      expect(screen.queryByRole("textbox", { name: "Spreadsheet" })).not.toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Save settings" })).toBeDisabled();
      unmount();
    }
  });

  it("GUARD (green today): falls back to the REST controls, with Save enabled, when the connector list fails to load", () => {
    open(sheetsSource, { items: [], status: "failed" });
    expect(screen.getByRole("textbox", { name: "Endpoint path" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Save settings" })).toBeEnabled();
  });

  it("GUARD (green today): a SQL source's Save is never gated on the connectors loading", () => {
    open(sqlSource, { items: [], status: "loading" });
    expect(screen.getByRole("button", { name: "Save settings" })).toBeEnabled();
  });
});
