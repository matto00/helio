// HEL-2293: what a Google Sheets source's page says about the grant, for every row of the design's table (through the real
// SourceDetailPanel).

import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { AxiosError, AxiosHeaders } from "axios";

import { renderWithStore } from "../../../test/renderWithStore";
import { fetchConnectors } from "../../connectors/services/connectorEntityService";
import { fetchConnectors as fetchConnectorList } from "../../connectors/state/connectorsSlice";
import type { Connector } from "../../connectors/types/connector";
import { fetchRestPreview, refreshSource } from "../services/dataSourceService";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import type { DataSource } from "../types/dataSource";
import { SourceDetailPanel } from "../ui/SourceDetailPanel";
import { redirectToGoogle } from "./externalRedirect";
import * as grantService from "./googleSheetsGrantService";
import { takeReturnRecord } from "./googleSheetsReturnState";

jest.mock("../services/dataSourceService", () => ({
  fetchRestPreview: jest.fn(),
  fetchCsvPreview: jest.fn(),
  refreshSource: jest.fn(),
  fetchSources: jest.fn().mockResolvedValue([]),
  fetchSourceReferences: jest.fn(() => Promise.resolve([])),
  deleteSource: jest.fn(),
  updateSource: jest.fn(),
}));
jest.mock("../services/sourceConfigEditService", () => ({ patchSourceConfig: jest.fn() }));
jest.mock("../../connectors/services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
}));
jest.mock("./googleSheetsGrantService", () => ({
  ...jest.requireActual("./googleSheetsGrantService"),
  getGoogleSheetsGrantStatus: jest.fn(),
  startGoogleSheetsGrant: jest.fn(),
  disconnectGoogleSheetsGrant: jest.fn(),
}));
jest.mock("./externalRedirect", () => ({ redirectToGoogle: jest.fn() }));

const grant = jest.mocked(grantService);
const connectors = jest.mocked(fetchConnectors);
const ID = "3f2b8c1a-9d4e-4a7b-8c6f-1e2d3a4b5c6d";

const connector = (config: Connector["config"]): Connector => ({
  id: "conn-1",
  ownerId: "user-1",
  name: "Sheets",
  kind: "rest_api",
  baseUrl: "https://sheets.googleapis.com/v4",
  config,
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  dependentCount: 1,
  pending: false,
});
const sheets = connector({ authType: "oauth2", oauthProvider: "google_sheets" });

const source = (withSchema = true) =>
  ({
    id: ID,
    name: "Budget",
    type: "rest_api",
    createdAt: "2026-12-01T00:00:00Z",
    updatedAt: "2026-12-01T00:00:00Z",
    inferredSchema: (withSchema ? ["Zip", "a10", "a2"] : []).map((name) => ({ name })),
    config: {
      connectorId: "conn-1",
      parameters: { spreadsheetId: "abc", tab: "Sheet1", range: "A1:B3" },
    },
  }) as unknown as DataSource;

const NOT_CONNECTED =
  "Google Sheets is not connected, so this source can't be read. Connect Google Sheets to read it again.";
const CANT_OPEN =
  "If the connected Google account can't open this sheet, reconnect Google Sheets with an account that can. Helio keeps one Google account, so all your Google Sheets sources then use it.";
const OFF_TEXT =
  "Google Sheets is turned off for your account, so this source can't be read. The source and its saved data are kept.";

function renderPage(features: Record<string, boolean> = { googleSheets: true }, withSchema = true) {
  return renderWithStore(
    <SourceDetailPanel source={source(withSchema)} />,
    {
      auth: {
        status: "authenticated",
        currentUser: {
          id: "user-1",
          email: "a@example.com",
          displayName: null,
          avatarUrl: null,
          createdAt: "2026-01-01T00:00:00Z",
          tier: "owner",
          features,
        },
      },
    },
    `/sources/${ID}`,
  );
}

const button = (name: string) => screen.queryByRole("button", { name });
const noGrantButtons = () => {
  expect(button("Connect Google Sheets")).not.toBeInTheDocument();
  expect(button("Reconnect Google Sheets")).not.toBeInTheDocument();
  expect(button("Disconnect")).not.toBeInTheDocument();
};
const noNotice = () => {
  noGrantButtons();
  expect(
    screen.queryByText(/can't be read|turned off|can't open|Could not check/),
  ).not.toBeInTheDocument();
};
// Waits for the status answer to be applied, so that "nothing is shown" is read after it, not before.
const settled = async () => {
  await waitFor(() => expect(grant.getGoogleSheetsGrantStatus).toHaveBeenCalled());
  await act(async () => {
    await Promise.allSettled(grant.getGoogleSheetsGrantStatus.mock.results.map((r) => r.value));
  });
};

// The server's own texts, a preview's with the source's name in front (`GoogleSheetsMessages`).
const NO_ACCESS =
  "The Google account of the source's owner can't open this sheet. The source's owner can share the sheet with that account, or preview the source under Sources and reconnect Google Sheets with an account that can open it";
const REVOKED =
  "Google Sheets access was revoked or expired. The source's owner can reconnect Google Sheets on the source's page, under Sources";
const named = (text: string) => `Source "Budget": ${text}`;

const refused = (status?: number, message = named(NO_ACCESS)) =>
  new AxiosError(
    "refused",
    "ERR",
    undefined,
    undefined,
    status === undefined
      ? undefined
      : {
          status,
          statusText: "",
          data: { message },
          headers: {},
          config: { headers: new AxiosHeaders() },
        },
  );
const pressPreview = async () => {
  fireEvent.click(screen.getByRole("button", { name: /^(Preview|Reload)$/ }));
  await screen.findByRole("button", { name: /^(Preview|Reload)$/ });
};

beforeEach(() => {
  jest.clearAllMocks();
  window.sessionStorage.clear();
  connectors.mockResolvedValue([sheets]);
  grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: true });
});

describe("the Google Sheets source page's connection notice", () => {
  it("says nothing while connected and no read on the page failed", async () => {
    renderPage();
    await settled();
    noNotice();
  });

  it.each([
    ["another provider's", [connector({ authType: "bearer" })]],
    ["no", []],
  ])("asks nothing for a source on %s Connector", async (_, list) => {
    connectors.mockResolvedValue(list);
    renderPage();
    await act(async () => {
      await Promise.allSettled(connectors.mock.results.map((r) => r.value));
    });
    expect(grant.getGoogleSheetsGrantStatus).not.toHaveBeenCalled();
    noNotice();
  });

  it("says nothing while the Connector list or the status is loading, or the list failed", async () => {
    connectors.mockRejectedValue(new Error("down"));
    const failed = renderPage();
    await act(async () => {
      await Promise.allSettled(connectors.mock.results.map((r) => r.value));
    });
    noNotice();
    failed.unmount();
    connectors.mockResolvedValue([sheets]);
    grant.getGoogleSheetsGrantStatus.mockReturnValue(new Promise(() => {}));
    renderPage();
    await waitFor(() => expect(grant.getGoogleSheetsGrantStatus).toHaveBeenCalled());
    noNotice();
  });

  it("offers Connect without a grant and saves the way back", async () => {
    grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    grant.startGoogleSheetsGrant.mockResolvedValue("https://accounts.google.com/o?x=1");
    jest.mocked(fetchRestPreview).mockResolvedValue({ rows: [{ a2: 1, a10: 2, Zip: 3 }] } as never);
    renderPage();
    expect(await screen.findByText(NOT_CONNECTED)).toBeInTheDocument();
    // HEL-2285: beside the notice, a preview is in the schema's order.
    await pressPreview();
    const preview = within(screen.getByRole("region", { name: "Preview" }));
    await preview.findByRole("columnheader", { name: "Zip" });
    const headers = preview.getAllByRole("columnheader").map((h) => h.textContent);
    expect(headers).toEqual(["Zip", "a10", "a2"]);
    expect(screen.getByText(NOT_CONNECTED)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Connect Google Sheets" }));
    await waitFor(() => expect(redirectToGoogle).toHaveBeenCalled());
    expect(takeReturnRecord("user-1")).toMatchObject({
      returnPath: `/sources/${ID}`,
      sourcePage: { id: ID, name: "Budget" },
    });
  });

  it.each([
    ["the account can't open the sheet", NO_ACCESS],
    ["access was revoked", REVOKED],
  ])("offers Reconnect after a preview says %s, until a preview works", async (_, text) => {
    jest.mocked(fetchRestPreview).mockRejectedValueOnce(refused(422, named(text)));
    jest.mocked(fetchRestPreview).mockResolvedValue({ rows: [{ qty: 1 }] } as never);
    renderPage();
    await settled();
    await pressPreview();
    expect(await screen.findByText(CANT_OPEN)).toBeInTheDocument();
    expect(button("Reconnect Google Sheets")).toBeInTheDocument();
    await pressPreview();
    await waitFor(() => expect(screen.queryByText(CANT_OPEN)).not.toBeInTheDocument());
    noGrantButtons();
  });

  it("offers Reconnect after a refresh says to reconnect", async () => {
    jest.mocked(refreshSource).mockRejectedValue(refused(422, NO_ACCESS));
    renderPage({ googleSheets: true }, false);
    await settled();
    fireEvent.click(screen.getByRole("button", { name: "Refresh source" }));
    expect(
      await screen.findByRole("button", { name: "Reconnect Google Sheets" }),
    ).toBeInTheDocument();
  });

  describe("while the Connector list has not arrived", () => {
    function heldList() {
      let release: (list: Connector[]) => void = () => {};
      connectors.mockReturnValue(new Promise((resolve) => (release = resolve)));
      return async () => {
        await act(async () => release([sheets]));
        await settled();
      };
    }

    it("keeps a failed preview, so Reconnect appears once it does", async () => {
      const arrive = heldList();
      jest.mocked(fetchRestPreview).mockRejectedValue(refused(422));
      renderPage();
      await pressPreview();
      await arrive();
      expect(
        await screen.findByRole("button", { name: "Reconnect Google Sheets" }),
      ).toBeInTheDocument();
    });

    it("forgets the failure once a preview works", async () => {
      const arrive = heldList();
      jest.mocked(fetchRestPreview).mockRejectedValueOnce(refused(422));
      jest.mocked(fetchRestPreview).mockResolvedValue({ rows: [{ qty: 1 }] } as never);
      renderPage();
      await pressPreview();
      await pressPreview();
      await arrive();
      noGrantButtons();
    });

    // Save waits while the list loads, so this is the list having failed and being asked for again.
    it("forgets the failure once saved settings clear the preview", async () => {
      connectors.mockRejectedValueOnce(new Error("down"));
      jest.mocked(fetchRestPreview).mockRejectedValue(refused(422));
      jest.mocked(patchSourceConfig).mockResolvedValue({ source: source() } as never);
      const { store } = renderPage();
      await act(async () => {
        await Promise.allSettled(connectors.mock.results.map((r) => r.value));
      });
      await pressPreview();
      fireEvent.click(screen.getByRole("button", { name: "Edit settings" }));
      fireEvent.change(await screen.findByRole("textbox", { name: /^Row cap/ }), {
        target: { value: "50" },
      });
      fireEvent.click(screen.getByRole("button", { name: "Save settings" }));
      const confirm = screen.queryByRole("button", { name: "Save and re-read" });
      if (confirm) fireEvent.click(confirm);
      await waitFor(() => expect(patchSourceConfig).toHaveBeenCalled());
      await waitFor(() => expect(screen.queryByText(named(NO_ACCESS))).not.toBeInTheDocument());
      await act(async () => {
        await store.dispatch(fetchConnectorList());
      });
      await settled();
      noGrantButtons();
    });
  });

  it("offers Connect when the failed read finds the grant gone", async () => {
    grant.getGoogleSheetsGrantStatus
      .mockResolvedValueOnce({ connected: true })
      .mockResolvedValue({ connected: false });
    jest.mocked(fetchRestPreview).mockRejectedValue(refused(422));
    renderPage();
    await settled();
    await pressPreview();
    expect(await screen.findByText(NOT_CONNECTED)).toBeInTheDocument();
  });

  // Reconnecting would not help any of these; all but the last two answer `422` too.
  it.each([
    [
      "a wrong tab",
      422,
      "Google Sheets can't read this tab and range. The source's owner can check both in the source's settings, under Sources. An Excel file has to be saved as a Google Sheet first",
    ],
    [
      "a deleted sheet",
      422,
      "Google Sheets can't find this sheet; it may have been deleted. The source's owner can restore it in Google Drive, or choose another sheet in the source's settings, under Sources",
    ],
    [
      "a repeated header",
      422,
      "The header cells 1 and 3 have the same name. Each column needs its own name",
    ],
    ["an outage", 503, "Google Sheets is unavailable right now; try again shortly"],
    ["no answer", undefined, ""],
  ])("offers no Reconnect after %s", async (_, status, text) => {
    jest.mocked(fetchRestPreview).mockRejectedValue(refused(status, named(text)));
    renderPage();
    await settled();
    await pressPreview();
    await settled();
    noGrantButtons();
    expect(screen.queryByText(CANT_OPEN)).not.toBeInTheDocument();
  });

  it("takes Reconnect away when saved settings clear the preview", async () => {
    jest.mocked(fetchRestPreview).mockRejectedValue(refused(422));
    jest.mocked(patchSourceConfig).mockResolvedValue({ source: source() } as never);
    renderPage();
    await settled();
    await pressPreview();
    await screen.findByText(CANT_OPEN);
    fireEvent.click(screen.getByRole("button", { name: "Edit settings" }));
    fireEvent.change(await screen.findByRole("textbox", { name: "Range" }), {
      target: { value: "A1:C9" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Save settings" }));
    fireEvent.click(await screen.findByRole("button", { name: "Save and re-read" }));
    await waitFor(() => expect(screen.queryByText(CANT_OPEN)).not.toBeInTheDocument());
  });

  it("offers Retry when the status could not be read", async () => {
    grant.getGoogleSheetsGrantStatus
      .mockRejectedValueOnce(new Error("down"))
      .mockResolvedValue({ connected: false });
    renderPage();
    expect(
      await screen.findByText("Could not check your Google Sheets connection."),
    ).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText(NOT_CONNECTED)).toBeInTheDocument();
  });

  it("says Google Sheets is not available yet when start answers 503", async () => {
    grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    grant.startGoogleSheetsGrant.mockRejectedValue(
      new grantService.GoogleSheetsGrantStartError("unavailable"),
    );
    renderPage();
    fireEvent.click(await screen.findByRole("button", { name: "Connect Google Sheets" }));
    expect(await screen.findByText("Google Sheets is not available yet.")).toBeInTheDocument();
    noGrantButtons();
  });

  it.each([
    ["no grant", false],
    ["a grant", true],
  ])("offers no Connect or Reconnect while off, with %s", async (_, connected) => {
    grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected });
    jest.mocked(fetchRestPreview).mockRejectedValue(refused(422));
    renderPage({});
    expect(await screen.findByText(OFF_TEXT)).toBeInTheDocument();
    await settled();
    await pressPreview();
    await settled();
    noGrantButtons();
    if (connected) {
      const link = screen.getByRole("link", { name: "Settings" });
      expect(link.closest("p")?.textContent).toBe(
        "Google Sheets is still connected. You can disconnect it in Settings.",
      );
      expect(link).toHaveAttribute("href", "/settings#connected-accounts");
    } else {
      expect(screen.queryByRole("link", { name: "Settings" })).not.toBeInTheDocument();
    }
  });
});
