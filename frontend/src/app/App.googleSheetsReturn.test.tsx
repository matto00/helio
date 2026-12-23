// HEL-514 D6: the round trip back from Google, through the REAL app shell. Every test renders with StrictMode (as main.tsx does, so
// the Sources page's unmount cleanup and the effects run twice at mount) and STARTS at the landing `/home?googleSheets=<status>`
// with a saved record, not at a preloaded route.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import brandsOn from "../../../shared-test-fixtures/connector-brands/brands.json";
import type { ConnectorBrand } from "../features/connectors/connectorBrands";
import type { Connector } from "../features/connectors/types/connector";
import { listConnectorBrands } from "../features/sources/services/connectorService";
import { fetchConnectors } from "../features/connectors/services/connectorEntityService";
import { createRestSource, fetchSources } from "../features/sources/services/dataSourceService";
import * as grantService from "../features/sources/googleSheets/googleSheetsGrantService";
import {
  RETURN_KEY,
  saveCreatedSourceRecord,
  saveValuesRecord,
  type SheetsFormValues,
} from "../features/sources/googleSheets/googleSheetsReturnState";
import { setAddSourceModalOpen } from "../features/sources/state/sourcesSlice";
import { renderApp } from "./test/AppFixtures";

jest.mock("../features/pipelines/services/outputService", () =>
  require("./test/AppMockFactories").outputServiceMock(),
);
jest.mock("../features/connectors/services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
}));
jest.mock("../features/sources/services/connectorService", () =>
  require("./test/AppMockFactories").connectorServiceMock(),
);
jest.mock("../features/folders/services/resourceFolderService", () =>
  require("./test/AppMockFactories").resourceFolderServiceMock(),
);
jest.mock("../features/dashboards/services/dashboardFolderService", () =>
  require("./test/AppMockFactories").dashboardFolderServiceMock(),
);
jest.mock("../features/pipelines/services/pipelineScheduleListService", () =>
  require("./test/AppMockFactories").pipelineScheduleListServiceMock(),
);
jest.mock("../features/dashboards/services/dashboardService", () =>
  require("./test/AppMockFactories").dashboardServiceMock(),
);
jest.mock("../features/panels/services/panelService", () =>
  require("./test/AppMockFactories").panelServiceMock(),
);
jest.mock("../features/sources/services/dataSourceService", () => ({
  fetchSources: jest.fn(),
  createRestSource: jest.fn(),
}));
jest.mock("../features/pipelines/services/pipelineService", () =>
  require("./test/AppMockFactories").pipelineServiceMock(),
);
jest.mock("../features/assistant/services/assistantConversationsService", () =>
  require("./test/AppMockFactories").assistantConversationsServiceMock(),
);
jest.mock("../features/auth/services/authService", () =>
  require("./test/AppMockFactories").authServiceMock(),
);
jest.mock("../features/sources/googleSheets/googleSheetsGrantService", () => {
  const actual = jest.requireActual<typeof grantService>(
    "../features/sources/googleSheets/googleSheetsGrantService",
  );
  return {
    GoogleSheetsGrantStartError: actual.GoogleSheetsGrantStartError,
    getGoogleSheetsGrantStatus: jest.fn(),
    startGoogleSheetsGrant: jest.fn(),
    disconnectGoogleSheetsGrant: jest.fn(),
  };
});
jest.mock("../features/sources/googleSheets/externalRedirect", () => ({
  redirectToGoogle: jest.fn(),
}));

const USER = "test-user";
const values: SheetsFormValues = {
  name: "Budget",
  connectorId: "conn-1",
  spreadsheet: "abc_123",
  tab: "Sheet1",
  range: "A1:D20",
};
const sheetsConnector: Connector = {
  id: "conn-1",
  ownerId: USER,
  name: "My Sheets",
  kind: "rest_api",
  baseUrl: "https://sheets.googleapis.com/v4",
  config: { authType: "oauth2", oauthProvider: "google_sheets", brand: "google_sheets" },
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
};

const landing = (status = "connected") => `/home?googleSheets=${status}`;
const modal = () => screen.queryByRole("dialog", { name: "Add data source", hidden: true });
const toastTexts = (store: ReturnType<typeof renderApp>["store"]) =>
  store.getState().toasts.items.map((t) => t.message);

beforeEach(() => {
  jest.clearAllMocks();
  window.sessionStorage.clear();
  window.localStorage.clear();
  // HEL-2216 D2b set-up: Google Sheets is off by default, so the brand list the server returns for a user it is ON for is stated here.
  jest.mocked(listConnectorBrands).mockResolvedValue(brandsOn as ConnectorBrand[]);
  jest.mocked(fetchSources).mockResolvedValue([]);
  jest.mocked(fetchConnectors).mockResolvedValue([sheetsConnector]);
  jest.mocked(grantService.getGoogleSheetsGrantStatus).mockResolvedValue({ connected: true });
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

async function openedWithValues(route = "/sources", status = "connected", nested = false) {
  saveValuesRecord(USER, route, "google_sheets", values, Date.now(), nested);
  const rendered = renderApp({ initialPath: landing(status), strictMode: true });
  expect(
    await screen.findByRole("dialog", { name: "Add data source", hidden: true }),
  ).toHaveAttribute("open");
  return rendered;
}

describe("the landing /home?googleSheets=<status> through the real shell (StrictMode)", () => {
  it("round trip to /sources: the Add source modal is open on Google Sheets with the saved values, Create enabled, the record spent", async () => {
    const { store } = await openedWithValues("/sources");
    await waitFor(() => expect(document.querySelector(".sources-page")).toBeInTheDocument());
    expect(screen.getByRole("radio", { name: "Google Sheets" })).toHaveAttribute(
      "aria-checked",
      "true",
    );
    expect((screen.getByLabelText("Spreadsheet") as HTMLInputElement).value).toBe("abc_123");
    expect((screen.getByLabelText("Tab") as HTMLInputElement).value).toBe("Sheet1");
    expect((screen.getByLabelText("Range") as HTMLInputElement).value).toBe("A1:D20");
    expect((screen.getByLabelText("Source name") as HTMLInputElement).value).toBe("Budget");
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Create source" })).toBeEnabled(),
    );
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
    expect(store.getState().sources.addSourceReopen).not.toBeNull();
    // StrictMode ran the landing effect twice: one outcome notice, not a second "nothing saved" one.
    expect(toastTexts(store)).toHaveLength(1);
  });

  it("round trip to another route (/pipelines): the shell's own instance opens it there", async () => {
    await openedWithValues("/pipelines");
    expect(screen.getByRole("radio", { name: "Google Sheets" })).toHaveAttribute(
      "aria-checked",
      "true",
    );
    expect((screen.getByLabelText("Spreadsheet") as HTMLInputElement).value).toBe("abc_123");
    expect(document.querySelector(".sources-page")).not.toBeInTheDocument();
  });

  it("a created-source record opens no form: the notice names the source (connected and failed statuses)", async () => {
    saveCreatedSourceRecord(USER, "/sources", { id: "s1", name: "Budget" });
    const first = renderApp({ initialPath: landing(), strictMode: true });
    await waitFor(() => expect(document.querySelector(".sources-page")).toBeInTheDocument());
    expect(toastTexts(first.store)).toEqual([
      "Google Sheets connected. Refresh Budget to read it.",
    ]);
    expect(modal()).not.toBeInTheDocument();
    expect(first.store.getState().sources.addSourceReopen).toBeNull();
    first.unmount();

    saveCreatedSourceRecord(USER, "/sources", { id: "s1", name: "Budget" });
    const second = renderApp({ initialPath: landing("access_denied"), strictMode: true });
    await waitFor(() => expect(document.querySelector(".sources-page")).toBeInTheDocument());
    expect(toastTexts(second.store)).toHaveLength(1);
    expect(toastTexts(second.store)[0]).toMatch(/declined/);
    expect(modal()).not.toBeInTheDocument();
  });

  it("a failed status with saved values reopens the form and says why it failed", async () => {
    const { store } = await openedWithValues("/sources", "access_denied");
    expect(toastTexts(store)[0]).toMatch(/declined/);
    expect((screen.getByLabelText("Spreadsheet") as HTMLInputElement).value).toBe("abc_123");
  });

  it("nothing saved: stays on Home with a short notice and opens nothing", async () => {
    const { store } = renderApp({ initialPath: landing(), strictMode: true });
    await waitFor(() => expect(toastTexts(store)).toHaveLength(1));
    expect(toastTexts(store)[0]).toMatch(/Add source/);
    expect(modal()).not.toBeInTheDocument();
    expect(document.querySelector(".sources-page")).not.toBeInTheDocument();
  });

  it("a stale record (older than 15 minutes) is ignored", async () => {
    saveValuesRecord(USER, "/sources", "google_sheets", values, Date.now() - 16 * 60 * 1000);
    const { store } = renderApp({ initialPath: landing(), strictMode: true });
    await waitFor(() => expect(toastTexts(store)).toHaveLength(1));
    expect(modal()).not.toBeInTheDocument();
    expect(store.getState().sources.addSourceReopen).toBeNull();
  });

  it("another user's record is not shown", async () => {
    saveValuesRecord("someone-else", "/sources", "google_sheets", values);
    const { store } = renderApp({ initialPath: landing(), strictMode: true });
    await waitFor(() => expect(toastTexts(store)).toHaveLength(1));
    expect(modal()).not.toBeInTheDocument();
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
  });

  it("a nested host's return restores the route and the Add source step and says the outer step is not restored", async () => {
    await openedWithValues("/pipelines", "connected", true);
    expect(
      screen.getByText("Finish adding the source, then return to your pipeline."),
    ).toBeInTheDocument();
  });

  it("a nested return drops the 'return to your pipeline' line once the source exists", async () => {
    jest.mocked(createRestSource).mockResolvedValue({
      source: { id: "src-9", name: "Budget" },
      fetchError: "unreadable",
    } as never);
    await openedWithValues("/sources", "connected", true);
    expect(screen.getByText(/then return to your pipeline/)).toBeInTheDocument();
    const create = await screen.findByRole("button", { name: "Create source" });
    await waitFor(() => expect(create).toBeEnabled());
    fireEvent.click(create);
    await screen.findByText(/Created, but the sheet could not be read yet/);
    expect(screen.queryByText(/then return to your pipeline/)).not.toBeInTheDocument();
  });

  it("an ordinary reopen carries no nested line", async () => {
    await openedWithValues("/sources");
    expect(screen.queryByText(/then return to your pipeline/)).not.toBeInTheDocument();
  });
});

describe("what keeps and what clears the reopen", () => {
  it("a create that answers a fetchError after the return keeps the modal open with the server text and Reconnect, no Create; Close clears it", async () => {
    jest.mocked(createRestSource).mockResolvedValue({
      source: { id: "src-9", name: "Budget" },
      fetchError: "Unable to parse range: Sheet1!A1:D20",
    } as never);
    const { store } = await openedWithValues("/sources");
    const create = await screen.findByRole("button", { name: "Create source" });
    await waitFor(() => expect(create).toBeEnabled());
    fireEvent.click(create);

    expect(
      await screen.findByText(/Created, but the sheet could not be read yet/),
    ).toBeInTheDocument();
    expect(
      screen
        .getAllByRole("alert")
        .some((a) => a.textContent?.includes("Unable to parse range: Sheet1!A1:D20")),
    ).toBe(true);
    expect(screen.getByRole("button", { name: "Reconnect Google Sheets" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Create source" })).not.toBeInTheDocument();
    // The source exists: the name field no longer does anything, so it is not offered as editable.
    expect(screen.getByLabelText("Source name")).toBeDisabled();
    expect(modal()).toBeInTheDocument();
    expect(store.getState().sources.addSourceReopen).not.toBeNull();

    fireEvent.click(
      screen
        .getAllByRole("button", { name: "Close" })
        .find((b) => b.textContent === "Close") as HTMLElement,
    );
    await waitFor(() => expect(modal()).not.toBeInTheDocument());
    expect(store.getState().sources.addSourceReopen).toBeNull();
  });

  it("restored values apply to the first mount only: another tile and back shows an empty form", async () => {
    await openedWithValues("/sources");
    fireEvent.click(screen.getByRole("radio", { name: "CSV File" }));
    expect(screen.queryByLabelText("Spreadsheet")).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("radio", { name: "Google Sheets" }));
    expect((await screen.findByLabelText("Spreadsheet")) as HTMLInputElement).toHaveValue("");
    expect(screen.getByLabelText("Tab")).toHaveValue("");
    expect(screen.getByLabelText("Range")).toHaveValue("");
  });

  it("after a fetchError the same path does not bring the values back: a second source cannot be created from them", async () => {
    jest.mocked(createRestSource).mockResolvedValue({
      source: { id: "src-9", name: "Budget" },
      fetchError: "server said no",
    } as never);
    await openedWithValues("/sources");
    const create = await screen.findByRole("button", { name: "Create source" });
    await waitFor(() => expect(create).toBeEnabled());
    fireEvent.click(create);
    await screen.findByText(/Created, but the sheet could not be read yet/);
    fireEvent.click(screen.getByRole("radio", { name: "CSV File" }));
    fireEvent.click(screen.getByRole("radio", { name: "Google Sheets" }));
    expect(await screen.findByLabelText("Spreadsheet")).toHaveValue("");
    expect(screen.getByLabelText("Tab")).toHaveValue("");
    expect(screen.getByLabelText("Range")).toHaveValue("");
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(jest.mocked(createRestSource)).toHaveBeenCalledTimes(1);
  });

  it("closing the restored modal clears it: the next Add source opens empty on the default tile", async () => {
    const { store } = await openedWithValues("/sources");
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    await waitFor(() => expect(modal()).not.toBeInTheDocument());
    expect(store.getState().sources.addSourceReopen).toBeNull();
    store.dispatch(setAddSourceModalOpen(true));
    expect(
      await screen.findByRole("dialog", { name: "Add data source", hidden: true }),
    ).toBeTruthy();
    expect(screen.getByRole("radio", { name: "REST API" })).toHaveAttribute("aria-checked", "true");
    expect(screen.queryByLabelText("Spreadsheet")).not.toBeInTheDocument();
  });

  it("a successful create after the return closes the modal and clears the reopen", async () => {
    jest.mocked(createRestSource).mockResolvedValue({
      source: { id: "src-9", name: "Budget" },
    } as never);
    const { store } = await openedWithValues("/sources");
    const create = await screen.findByRole("button", { name: "Create source" });
    await waitFor(() => expect(create).toBeEnabled());
    fireEvent.click(create);
    await waitFor(() => expect(modal()).not.toBeInTheDocument());
    expect(store.getState().sources.addSourceReopen).toBeNull();
  });

  it("leaving the saved route after reaching it clears the reopen and closes the modal", async () => {
    const { store } = await openedWithValues("/sources");
    await waitFor(() => expect(document.querySelector(".sources-page")).toBeInTheDocument());
    fireEvent.click(screen.getAllByRole("link", { name: /Pipelines/ })[0]!);
    await waitFor(() => expect(store.getState().sources.addSourceReopen).toBeNull());
    await waitFor(() => expect(modal()).not.toBeInTheDocument());
  });
});
