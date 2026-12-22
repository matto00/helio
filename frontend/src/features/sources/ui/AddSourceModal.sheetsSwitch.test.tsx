// HEL-514 skeptic-final-2: a Sheets create that is still running when the user picks another tile. The Sheets form unmounts, but the
// request completes. Reproduction (red before any fix): what is said, whether the modal closes, whether what they type is kept.

import { act, fireEvent, screen, waitFor } from "@testing-library/react";

// HEL-2216 set-up: the client shows the Sheets tile only for a user the flag is on for, so these specs render as one.
import { renderWithSheetsOn as renderWithStore } from "../../../test/sheetsOn";
import brandsOn from "../../../../../shared-test-fixtures/connector-brands/brands.json";
import type { ConnectorBrand } from "../../connectors/connectorBrands";
import { listConnectorBrands } from "../services/connectorService";
import { fetchConnectors } from "../../connectors/services/connectorEntityService";
import type { Connector } from "../../connectors/types/connector";
import * as grantService from "../googleSheets/googleSheetsGrantService";
import { createRestSource } from "../services/dataSourceService";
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
jest.mock("../googleSheets/googleSheetsGrantService", () => ({
  ...jest.requireActual("../googleSheets/googleSheetsGrantService"),
  getGoogleSheetsGrantStatus: jest.fn(() => Promise.resolve({ connected: true })),
}));

const sheetsConnector: Connector = {
  id: "conn-1",
  ownerId: "u1",
  name: "Google Sheets",
  kind: "rest_api",
  baseUrl: "https://sheets.googleapis.com/v4",
  config: { authType: "oauth2", oauthProvider: "google_sheets", brand: "google_sheets" },
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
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
  // HEL-2216 D2b set-up: the server's list for a user Sheets is ON for (the fallback no longer carries it).
  jest.mocked(listConnectorBrands).mockResolvedValue(brandsOn as ConnectorBrand[]);
  jest.mocked(fetchConnectors).mockResolvedValue([sheetsConnector]);
  jest
    .mocked(grantService.getGoogleSheetsGrantStatus)
    .mockResolvedValue({ connected: true } as never);
});

async function startSheetsCreate(leave: "tile" | "close" = "tile") {
  let settle: (r: unknown, ok?: boolean) => void = () => {};
  jest.mocked(createRestSource).mockReturnValue(
    new Promise((resolve, reject) => {
      settle = (r, ok = true) => (ok ? resolve(r as never) : reject(r));
    }) as never,
  );
  const onClose = jest.fn();
  const onCreated = jest.fn();
  const { store, unmount } = renderWithStore(
    <AddSourceModal onClose={onClose} onCreated={onCreated} />,
  );
  fireEvent.click(await screen.findByRole("radio", { name: "Google Sheets" }));
  fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Budget" } });
  fireEvent.change(screen.getByLabelText("Spreadsheet"), { target: { value: "abc_123" } });
  fireEvent.change(screen.getByLabelText("Tab"), { target: { value: "Sheet1" } });
  fireEvent.change(screen.getByLabelText("Range"), { target: { value: "A1:D20" } });
  fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
  fireEvent.click(await screen.findByRole("option", { name: /Google Sheets/ }));
  await waitFor(() => expect(screen.getByRole("button", { name: "Create source" })).toBeEnabled());
  fireEvent.click(screen.getByRole("button", { name: "Create source" }));
  await waitFor(() => expect(createRestSource).toHaveBeenCalledTimes(1));
  if (leave === "close") {
    // The modal is closed (its host stops rendering it) while the create runs.
    unmount();
  } else {
    // The user picks another tile while the create is running, and types there.
    fireEvent.click(screen.getByRole("radio", { name: "Text/Markdown" }));
    fireEvent.change(screen.getByLabelText("Source name"), {
      target: { value: "Notes I am typing" },
    });
  }
  return { settle, onClose, onCreated, store };
}

const toasts = (store: { getState: () => unknown }) =>
  (store.getState() as { toasts: { items: { message: string; variant: string }[] } }).toasts.items;
const selectedSourceId = (store: { getState: () => unknown }) =>
  (store.getState() as { sources: { selectedSourceId: string | null } }).sources.selectedSourceId;
const OK = { source: { id: "src-1", name: "Budget" } };
const UNREAD = { ...OK, fetchError: "Unable to parse range: Sheet1!A1:D20" };

describe("a Sheets create that finishes after the user picked another tile", () => {
  it("success: says so, keeps the modal open, keeps what they are typing, does not advance the host or select the source", async () => {
    const { settle, onClose, onCreated, store } = await startSheetsCreate();
    await act(async () => settle(OK));
    expect(toasts(store)).toEqual([
      expect.objectContaining({ variant: "success", message: 'Data source "Budget" created.' }),
    ]);
    expect(onClose).not.toHaveBeenCalled();
    expect(onCreated).not.toHaveBeenCalled();
    expect(selectedSourceId(store)).toBeNull();
    expect((screen.getByLabelText("Source name") as HTMLInputElement).value).toBe(
      "Notes I am typing",
    );
  });

  it("fetchError: a warning toast with 'could not be read yet' and the server's text as is; the modal stays", async () => {
    const { settle, onClose, onCreated, store } = await startSheetsCreate();
    await act(async () => settle(UNREAD));
    const [toast] = toasts(store);
    expect(toast.variant).toBe("warning");
    expect(toast.message).toContain("could not be read yet: Unable to parse range: Sheet1!A1:D20");
    expect(onClose).not.toHaveBeenCalled();
    expect(onCreated).not.toHaveBeenCalled();
    expect((screen.getByLabelText("Source name") as HTMLInputElement).value).toBe(
      "Notes I am typing",
    );
  });

  it("failed create: an error toast, the modal stays", async () => {
    const { settle, onClose, store } = await startSheetsCreate();
    await act(async () => settle(new Error("boom"), false));
    expect(toasts(store)).toEqual([
      expect.objectContaining({ variant: "error", message: "Failed to create source." }),
    ]);
    expect(onClose).not.toHaveBeenCalled();
  });
});

describe("a Sheets create that finishes after the modal was closed", () => {
  it("success and fetchError are still said, and the host is not called", async () => {
    for (const [result, variant] of [
      [OK, "success"],
      [UNREAD, "warning"],
    ] as const) {
      jest.clearAllMocks();
      const { settle, onClose, onCreated, store } = await startSheetsCreate("close");
      await act(async () => settle(result));
      expect(toasts(store)[0].variant).toBe(variant);
      expect(onClose).not.toHaveBeenCalled();
      expect(onCreated).not.toHaveBeenCalled();
    }
  });

  it("failed create is said by an error toast", async () => {
    const { settle, store } = await startSheetsCreate("close");
    await act(async () => settle(new Error("boom"), false));
    expect(toasts(store)).toEqual([expect.objectContaining({ variant: "error" })]);
  });

  it("with the modal reopened before the create ends, the late result does not close the new modal", async () => {
    const { settle, onClose } = await startSheetsCreate("close");
    const reopenedOnClose = jest.fn();
    renderWithStore(<AddSourceModal onClose={reopenedOnClose} />);
    await screen.findByRole("radio", { name: "Google Sheets" });
    await act(async () => settle(OK));
    expect(reopenedOnClose).not.toHaveBeenCalled();
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByRole("dialog", { name: "Add data source" })).toHaveAttribute("open");
  });
});
