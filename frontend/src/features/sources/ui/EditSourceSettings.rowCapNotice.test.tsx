// HEL-2235: a re-read after a config edit can answer with `rowCapNotice`; the form closes on success, so the advisory must reach the
// toast store. Real form, hooks and store; only the network is mocked.

import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import type { Toast } from "../../toasts/state/toastsSlice";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import type { DataSource, RestSource } from "../types/dataSource";
import type { EditSourceResult } from "../types/sourceConfigEdit";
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

const NOTICE =
  "This source held 1500 rows when its schema was inferred, more than the 1000-row run cap. " +
  "Pipeline runs over this source will be truncated to 1000 rows.";

const restSource = {
  id: "src-rest",
  name: "Orders API",
  type: "rest_api",
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  inferredSchema: [],
  config: { connectorId: "conn-rest", endpoint: "/rows", method: "GET" },
} as unknown as RestSource;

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
  },
} as unknown as RestSource;

const sheetsConnector = {
  id: "conn-sheets",
  name: "Sheets",
  kind: "rest_api",
  config: { authType: "oauth2", oauthProvider: "google_sheets" },
};

const edits = [
  {
    kind: "REST endpoint",
    source: restSource,
    connectors: [],
    label: "Endpoint path",
    value: "/v2",
  },
  {
    kind: "Sheets range",
    source: sheetsSource,
    connectors: [sheetsConnector],
    label: "Range",
    value: "C1:D9",
  },
];

function open(source: RestSource, connectors: unknown[] = []) {
  const onClose = jest.fn();
  const view = renderWithStore(<EditSourceSettings source={source} onClose={onClose} />, {
    sources: { items: [source as DataSource], references: {}, referencesStatus: "succeeded" },
    connectors: { items: connectors, status: "succeeded", error: null, deleteConflict: {} },
  } as never);
  const toasts = () => (view.store.getState() as { toasts: { items: Toast[] } }).toasts.items;
  return { ...view, onClose, toasts };
}

function saveShapingEdit(label: string, value: string) {
  fireEvent.change(screen.getByRole("textbox", { name: label }), { target: { value } });
  fireEvent.click(screen.getByRole("button", { name: "Save settings" }));
  fireEvent.click(screen.getByRole("button", { name: "Save and re-read" }));
}

const stickyWarning = { variant: "warning", message: NOTICE, duration: 0 };

describe("EditSourceSettings row cap notice", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    patchMock.mockReset();
  });

  it.each(edits)(
    "shows the notice of a $kind edit as one sticky warning toast and closes",
    async ({ source, connectors, label, value }) => {
      patchMock.mockResolvedValue({ source: source as DataSource, rowCapNotice: NOTICE });
      const { onClose, toasts } = open(source, connectors);
      saveShapingEdit(label, value);
      await waitFor(() => expect(onClose).toHaveBeenCalled());
      expect(toasts()).toEqual([expect.objectContaining(stickyWarning)]);
    },
  );

  it("shows the notice when the form was left while the save was in flight", async () => {
    let answer: (result: EditSourceResult) => void = () => {};
    patchMock.mockReturnValue(new Promise<EditSourceResult>((resolve) => (answer = resolve)));
    const { unmount, onClose, toasts } = open(restSource);
    saveShapingEdit("Endpoint path", "/v2");
    unmount();
    expect(toasts()).toEqual([]);
    await act(async () => answer({ source: restSource as DataSource, rowCapNotice: NOTICE }));
    expect(onClose).toHaveBeenCalled();
    expect(toasts()).toEqual([expect.objectContaining(stickyWarning)]);
  });

  it("GUARD: an answer without a notice pushes no toast", async () => {
    patchMock.mockResolvedValue({ source: restSource as DataSource });
    const { onClose, toasts } = open(restSource);
    saveShapingEdit("Endpoint path", "/v2");
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(toasts()).toEqual([]);
  });

  it("GUARD: a failed re-read keeps the form open and pushes no toast", async () => {
    patchMock.mockResolvedValue({ source: restSource as DataSource, fetchError: "HTTP 500" });
    const { onClose, toasts } = open(restSource);
    saveShapingEdit("Endpoint path", "/v2");
    expect(await screen.findByText(/HTTP 500/)).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
    expect(toasts()).toEqual([]);
  });
});
