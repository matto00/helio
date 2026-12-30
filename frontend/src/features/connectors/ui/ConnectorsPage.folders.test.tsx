import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import * as folderService from "../../folders/services/resourceFolderService";
import { authReducer } from "../../auth/state/authSlice";
import { resourceFoldersReducer } from "../../folders/state/resourceFoldersSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import * as connectorEntityService from "../services/connectorEntityService";
import { connectorsReducer } from "../state/connectorsSlice";
import type { Connector } from "../types/connector";
import { ConnectorsPage } from "./ConnectorsPage";

jest.mock("../../folders/services/resourceFolderService");
jest.mock("../services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
  createConnector: jest.fn(),
  updateConnector: jest.fn(),
  deleteConnector: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));
jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  testConnection: jest.fn().mockResolvedValue({ ok: true, error: null }),
}));

const folders = jest.mocked(folderService);

function connector(id: string, name: string, updatedAt: string): Connector {
  return {
    id,
    ownerId: "u-1",
    name,
    kind: "rest_api",
    baseUrl: `https://${name.toLowerCase()}.example.com`,
    config: { authType: "bearer" },
    createdAt: "2026-08-01T00:00:00Z",
    updatedAt,
    dependentCount: 0,
    pending: false,
  };
}

const items = [
  connector("c-1", "Stripe", "2026-08-01T00:00:00Z"),
  connector("c-2", "Github", "2026-08-03T00:00:00Z"),
  connector("c-3", "Slack", "2026-08-02T00:00:00Z"),
];
const billing = { id: "f-1", name: "Billing", collapsed: false, createdAt: "2026-01-01T00:00:00Z" };
const eng = { id: "f-2", name: "Engineering", collapsed: false, createdAt: "2026-01-02T00:00:00Z" };

function renderPage(
  assignments: { itemId: string; folderId: string }[],
  folderList = [billing, eng],
) {
  folders.fetchResourceFolders.mockResolvedValue({ folders: folderList, assignments });
  jest.mocked(connectorEntityService.fetchConnectors).mockResolvedValue(items);
  const store = configureStore({
    reducer: {
      auth: authReducer,
      connectors: connectorsReducer,
      toasts: toastsReducer,
      resourceFolders: resourceFoldersReducer,
    },
    preloadedState: {
      connectors: { items, status: "idle" as const, error: null, deleteConflict: {} },
    },
  });
  return render(
    <Provider store={store}>
      <MemoryRouter>
        <ConnectorsPage />
      </MemoryRouter>
    </Provider>,
  );
}

describe("ConnectorsPage folders (HEL-2035)", () => {
  beforeEach(() => jest.resetAllMocks());

  it("groups connectors under their folder, then Unfiled, newest first inside each group", async () => {
    renderPage([
      { itemId: "c-1", folderId: "f-1" },
      { itemId: "c-2", folderId: "f-1" },
    ]);
    const group = await screen.findByRole("rowgroup", { name: "Folder Billing" });
    const names = within(group)
      .getAllByRole("row")
      .slice(1)
      .map((row) => row.textContent);
    expect(names[0]).toContain("Github");
    expect(names[1]).toContain("Stripe");
    expect(
      within(screen.getByRole("rowgroup", { name: "Unfiled" })).getByText("Slack"),
    ).toBeInTheDocument();
  });

  it("moves a connector with Move to in its actions menu, picked by keyboard-operable buttons", async () => {
    folders.moveResourceToFolder.mockResolvedValue();
    renderPage([{ itemId: "c-1", folderId: "f-1" }]);
    await screen.findByRole("rowgroup", { name: "Folder Billing" });
    fireEvent.click(screen.getByRole("button", { name: "Slack actions" }));
    fireEvent.click(screen.getByRole("menuitem", { name: "Move to…" }));
    fireEvent.click(
      within(screen.getByRole("group", { name: "Move Slack to folder" })).getByRole("button", {
        name: "Engineering",
      }),
    );
    await waitFor(() =>
      expect(
        within(screen.getByRole("rowgroup", { name: "Folder Engineering" })).getByText("Slack"),
      ).toBeInTheDocument(),
    );
    expect(folders.moveResourceToFolder).toHaveBeenCalledWith("connector", "c-3", "f-2");
  });

  it("keeps the saved collapse across a reload (the server value drives the group)", async () => {
    renderPage([{ itemId: "c-1", folderId: "f-1" }], [{ ...billing, collapsed: true }, eng]);
    const group = await screen.findByRole("rowgroup", { name: "Folder Billing" });
    expect(within(group).queryByText("Stripe")).not.toBeInTheDocument();
    expect(
      within(group).getByRole("button", { name: /^Billing\s*\d+$/, expanded: false }),
    ).toBeInTheDocument();
  });

  it("offers no Move to item before the user has a folder", async () => {
    renderPage([], []);
    await screen.findByText("Stripe");
    fireEvent.click(screen.getByRole("button", { name: "Stripe actions" }));
    expect(screen.queryByRole("menuitem", { name: "Move to…" })).not.toBeInTheDocument();
  });

  it("creates a folder from the toolbar", async () => {
    folders.createResourceFolder.mockResolvedValue({
      id: "f-9",
      name: "Payments",
      collapsed: false,
      createdAt: "2026-01-03T00:00:00Z",
    });
    renderPage([], []);
    await screen.findByText("Stripe");
    fireEvent.click(screen.getByRole("button", { name: "New folder" }));
    fireEvent.change(screen.getByLabelText("Folder name"), { target: { value: "Payments" } });
    fireEvent.submit(screen.getByLabelText("Folder name").closest("form") as HTMLFormElement);
    expect(await screen.findByRole("rowgroup", { name: "Folder Payments" })).toBeInTheDocument();
    expect(folders.createResourceFolder).toHaveBeenCalledWith("connector", "Payments");
  });
});
