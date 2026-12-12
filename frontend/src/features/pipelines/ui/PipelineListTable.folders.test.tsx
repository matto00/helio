import { fireEvent, screen, waitFor, within } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import * as folderService from "../../folders/services/resourceFolderService";
import { useResourceFolders } from "../../folders/ui/useResourceFolders";
import type { PipelineSummary } from "../types/pipelineStep";
import { PipelineListTable } from "./PipelineListTable";

jest.mock("../../folders/services/resourceFolderService");
const service = jest.mocked(folderService);

function pipeline(id: string, name: string, ownerId = "me", updatedAt = "2026-05-02T10:00:00Z") {
  return {
    id,
    name,
    ownerId,
    roots: [{ id: `r-${id}`, dataSourceId: "ds", dataSourceName: "Src" }],
    lastRunStatus: null,
    lastRunAt: null,
    lastRunRowCount: null,
    updatedAt,
  } as PipelineSummary;
}

const finance = { id: "f-1", name: "Finance", collapsed: false, createdAt: "2026-01-01T00:00:00Z" };
const ops = { id: "f-2", name: "Ops", collapsed: false, createdAt: "2026-01-02T00:00:00Z" };

const items = [
  pipeline("p-1", "Alpha", "me", "2026-05-01T10:00:00Z"),
  pipeline("p-2", "Bravo", "me", "2026-05-03T10:00:00Z"),
  pipeline("p-3", "Charlie", "someone-else", "2026-05-02T10:00:00Z"),
  pipeline("p-4", "Delta", "me", "2026-05-04T10:00:00Z"),
];

function Harness({
  onShare,
  onRequestDelete,
}: {
  onShare?: jest.Mock;
  onRequestDelete?: jest.Mock;
}) {
  const folderState = useResourceFolders("pipeline");
  return (
    <PipelineListTable
      pipelines={items}
      currentUserId="me"
      onShare={onShare}
      onRequestDelete={onRequestDelete}
      folderState={folderState}
    />
  );
}

function renderHarness(
  assignments: { itemId: string; folderId: string }[],
  folders = [finance, ops],
) {
  service.fetchResourceFolders.mockResolvedValue({ folders, assignments });
  const onShare = jest.fn();
  const onRequestDelete = jest.fn();
  renderWithStore(<Harness onShare={onShare} onRequestDelete={onRequestDelete} />);
  return { onShare, onRequestDelete };
}

function transfer() {
  const store: Record<string, string> = {};
  return {
    setData: (type: string, value: string) => {
      store[type] = value;
    },
    getData: (type: string) => store[type] ?? "",
    effectAllowed: "",
    dropEffect: "",
  };
}

describe("PipelineListTable folders (HEL-2035)", () => {
  beforeEach(() => jest.resetAllMocks());

  it("groups rows under their folder in creation order, then Unfiled, sorting rows inside each group", async () => {
    renderHarness([
      { itemId: "p-1", folderId: "f-1" },
      { itemId: "p-2", folderId: "f-1" },
      { itemId: "p-3", folderId: "f-2" },
    ]);
    const financeGroup = await screen.findByRole("rowgroup", { name: "Folder Finance" });
    // Default sort is Updated, newest first: Bravo (05-03) before Alpha (05-01).
    expect(
      within(financeGroup)
        .getAllByRole("link")
        .map((a) => a.textContent),
    ).toEqual(["Bravo", "Alpha"]);
    const groups = screen.getAllByRole("rowgroup").slice(1);
    expect(groups.map((g) => g.getAttribute("aria-label"))).toEqual([
      "Folder Finance",
      "Folder Ops",
      "Unfiled",
    ]);
    expect(
      within(screen.getByRole("rowgroup", { name: "Unfiled" })).getByRole("link", {
        name: "Delta",
      }),
    ).toBeInTheDocument();
  });

  it("collapses a folder and keeps the choice on the server", async () => {
    service.updateResourceFolder.mockResolvedValue({ ...finance, collapsed: true });
    renderHarness([{ itemId: "p-1", folderId: "f-1" }]);
    const group = await screen.findByRole("rowgroup", { name: "Folder Finance" });
    fireEvent.click(within(group).getByRole("button", { expanded: true }));
    await waitFor(() =>
      expect(
        within(screen.getByRole("rowgroup", { name: "Folder Finance" })).queryByRole("link", {
          name: "Alpha",
        }),
      ).not.toBeInTheDocument(),
    );
    expect(service.updateResourceFolder).toHaveBeenCalledWith("pipeline", "f-1", {
      collapsed: true,
    });
  });

  it("puts a folder back and says so beside it when saving its collapse fails", async () => {
    service.updateResourceFolder.mockRejectedValue(new Error("nope"));
    renderHarness([{ itemId: "p-1", folderId: "f-1" }]);
    const group = await screen.findByRole("rowgroup", { name: "Folder Finance" });
    fireEvent.click(within(group).getByRole("button", { expanded: true }));
    const after = screen.getByRole("rowgroup", { name: "Folder Finance" });
    expect(await within(after).findByText("Failed to save folder state.")).toBeInTheDocument();
    expect(within(after).getByRole("link", { name: "Alpha" })).toBeInTheDocument();
    expect(within(after).getByRole("button", { expanded: true })).toBeInTheDocument();
  });

  // HEL-2077: the list now carries pipelines shared with the caller (here "Charlie", owned by someone else). A shared
  // row is marked, offers Move to, and has neither Share nor Delete (both owner-only).
  it("shows Move to on every row, Share and Delete on the caller's own rows only, and marks the shared one", async () => {
    const { onShare, onRequestDelete } = renderHarness([]);
    await screen.findByRole("rowgroup", { name: "Folder Finance" });
    for (const name of ["Alpha", "Bravo", "Charlie", "Delta"]) {
      expect(screen.getByRole("button", { name: `Move ${name}` })).toBeInTheDocument();
    }
    expect(screen.queryByRole("button", { name: "Share Charlie" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Delete Charlie" })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Share Alpha" }));
    expect(onShare).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole("button", { name: "Delete Alpha" }));
    expect(onRequestDelete).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("link", { name: "Charlie (Shared)" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Alpha" })).toBeInTheDocument();
    expect(
      screen.getAllByText("Shared", { selector: ".pipeline-list-table__shared-badge" }),
    ).toHaveLength(1);
  });

  it("trusts the server's accessRole over the owner id, and treats a row with neither as shared", async () => {
    service.fetchResourceFolders.mockResolvedValue({ folders: [finance], assignments: [] });
    function RoleHarness() {
      const folderState = useResourceFolders("pipeline");
      return (
        <PipelineListTable
          pipelines={[
            { ...pipeline("p-1", "Edited", "other"), accessRole: "editor" },
            { ...pipeline("p-2", "Mine", "other"), accessRole: "owner" },
            { ...pipeline("p-3", "Bare", "me"), ownerId: undefined },
          ]}
          currentUserId="me"
          onShare={jest.fn()}
          onRequestDelete={jest.fn()}
          folderState={folderState}
        />
      );
    }
    renderWithStore(<RoleHarness />);
    await screen.findByRole("rowgroup", { name: "Folder Finance" });
    expect(screen.getByRole("link", { name: "Edited (Shared)" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Bare (Shared)" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Mine" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Delete Mine" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Delete Edited" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Delete Bare" })).not.toBeInTheDocument();
  });

  it("moves a row to a folder, and to Unfiled, from the keyboard-operable picker", async () => {
    service.moveResourceToFolder.mockResolvedValue();
    renderHarness([{ itemId: "p-1", folderId: "f-1" }]);
    await screen.findByRole("rowgroup", { name: "Folder Finance" });
    fireEvent.click(screen.getByRole("button", { name: "Move Alpha" }));
    const picker = screen.getByRole("group", { name: "Move Alpha to folder" });
    expect(within(picker).getByRole("button", { name: "Finance" })).toBeDisabled();
    fireEvent.click(within(picker).getByRole("button", { name: "Ops" }));
    await waitFor(() =>
      expect(
        within(screen.getByRole("rowgroup", { name: "Folder Ops" })).getByRole("link", {
          name: "Alpha",
        }),
      ).toBeInTheDocument(),
    );
    expect(service.moveResourceToFolder).toHaveBeenCalledWith("pipeline", "p-1", "f-2");

    fireEvent.click(screen.getByRole("button", { name: "Move Alpha" }));
    fireEvent.click(
      within(screen.getByRole("group", { name: "Move Alpha to folder" })).getByRole("button", {
        name: "Unfiled",
      }),
    );
    await waitFor(() =>
      expect(
        within(screen.getByRole("rowgroup", { name: "Unfiled" })).getByRole("link", {
          name: "Alpha",
        }),
      ).toBeInTheDocument(),
    );
    expect(service.moveResourceToFolder).toHaveBeenLastCalledWith("pipeline", "p-1", null);
  });

  it("moves a row by dragging it onto a folder", async () => {
    service.moveResourceToFolder.mockResolvedValue();
    renderHarness([{ itemId: "p-1", folderId: "f-1" }]);
    await screen.findByRole("rowgroup", { name: "Folder Finance" });
    const row = screen.getByRole("link", { name: "Delta" }).closest("tr") as HTMLElement;
    expect(row).toHaveAttribute("draggable", "true");
    const dt = transfer();
    fireEvent.dragStart(row, { dataTransfer: dt });
    const header = within(screen.getByRole("rowgroup", { name: "Folder Ops" })).getAllByRole(
      "row",
    )[0];
    fireEvent.dragOver(header, { dataTransfer: dt });
    fireEvent.drop(header, { dataTransfer: dt });
    await waitFor(() =>
      expect(service.moveResourceToFolder).toHaveBeenCalledWith("pipeline", "p-4", "f-2"),
    );
  });

  it("accepts a drop anywhere on a folder's body, on one of its rows, and shows the drop state on the body", async () => {
    service.moveResourceToFolder.mockResolvedValue();
    renderHarness([{ itemId: "p-1", folderId: "f-1" }]);
    await screen.findByRole("rowgroup", { name: "Folder Finance" });
    const dragged = screen.getByRole("link", { name: "Delta" }).closest("tr") as HTMLElement;
    const dt = transfer();
    fireEvent.dragStart(dragged, { dataTransfer: dt });
    const target = within(screen.getByRole("rowgroup", { name: "Folder Finance" })).getByRole(
      "link",
      { name: "Alpha" },
    );
    fireEvent.dragOver(target, { dataTransfer: dt });
    expect(screen.getByRole("rowgroup", { name: "Folder Finance" })).toHaveClass(
      "folder-table__body--drop",
    );
    fireEvent.drop(target, { dataTransfer: dt });
    await waitFor(() =>
      expect(service.moveResourceToFolder).toHaveBeenCalledWith("pipeline", "p-4", "f-1"),
    );
  });

  it("reports a failed move and puts the row back", async () => {
    service.moveResourceToFolder.mockRejectedValue(new Error("nope"));
    renderHarness([{ itemId: "p-1", folderId: "f-1" }]);
    await screen.findByRole("rowgroup", { name: "Folder Finance" });
    fireEvent.click(screen.getByRole("button", { name: "Move Alpha" }));
    fireEvent.click(
      within(screen.getByRole("group", { name: "Move Alpha to folder" })).getByRole("button", {
        name: "Ops",
      }),
    );
    expect(await screen.findByText("Failed to move item.")).toBeInTheDocument();
    expect(
      within(screen.getByRole("rowgroup", { name: "Folder Finance" })).getByRole("link", {
        name: "Alpha",
      }),
    ).toBeInTheDocument();
  });

  it("renders the plain single-body table, with no Move to, when the user has no folders", async () => {
    renderHarness([], []);
    await screen.findByRole("link", { name: "Alpha" });
    expect(screen.getAllByRole("rowgroup")).toHaveLength(2);
    expect(screen.queryByRole("button", { name: "Move Alpha" })).not.toBeInTheDocument();
  });
});
