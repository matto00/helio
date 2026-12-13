import { fireEvent, screen, waitFor, within } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import * as folderService from "../../folders/services/resourceFolderService";
import { useResourceFolders } from "../../folders/ui/useResourceFolders";
import type { DataSource } from "../types/dataSource";
import { SourceListTable } from "./SourceListTable";

jest.mock("../../folders/services/resourceFolderService");
const service = jest.mocked(folderService);

function source(id: string, name: string, updatedAt: string) {
  return {
    id,
    name,
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt,
    inferredSchema: [],
    type: "dataset",
    config: { rows: [] },
  } as unknown as DataSource;
}

const finance = { id: "f-1", name: "Finance", collapsed: false, createdAt: "2026-01-01T00:00:00Z" };
const ops = { id: "f-2", name: "Ops", collapsed: false, createdAt: "2026-01-02T00:00:00Z" };

const items = [
  source("s-1", "Alpha", "2026-05-01T10:00:00Z"),
  source("s-2", "Bravo", "2026-05-03T10:00:00Z"),
  source("s-3", "Charlie", "2026-05-02T10:00:00Z"),
];

function Harness({ onRequestDelete }: { onRequestDelete: jest.Mock }) {
  const folderState = useResourceFolders("source");
  return (
    <SourceListTable
      sources={items}
      references={{}}
      referencesLoaded={true}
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
  const onRequestDelete = jest.fn();
  renderWithStore(<Harness onRequestDelete={onRequestDelete} />);
  return { onRequestDelete };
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

describe("SourceListTable folders (HEL-2035)", () => {
  beforeEach(() => jest.resetAllMocks());

  it("groups rows under their folder in creation order, then Unfiled, sorting inside each group", async () => {
    renderHarness([
      { itemId: "s-1", folderId: "f-1" },
      { itemId: "s-2", folderId: "f-1" },
    ]);
    const group = await screen.findByRole("rowgroup", { name: "Folder Finance" });
    expect(
      within(group)
        .getAllByRole("link")
        .map((a) => a.textContent),
    ).toEqual(["Bravo", "Alpha"]);
    expect(
      screen
        .getAllByRole("rowgroup")
        .slice(1)
        .map((g) => g.getAttribute("aria-label")),
    ).toEqual(["Folder Finance", "Folder Ops", "Unfiled"]);
    expect(
      within(screen.getByRole("rowgroup", { name: "Unfiled" })).getByRole("link", {
        name: "Charlie",
      }),
    ).toBeInTheDocument();
  });

  it("marks the table foldered while the user has any folder, even when every folder is empty: an empty folder header is pinned like any other (HEL-2106)", async () => {
    renderHarness([]);
    await screen.findByRole("rowgroup", { name: "Folder Finance" });
    expect(screen.getByRole("rowgroup", { name: "Folder Ops" })).toBeInTheDocument();
    // Guard: no source is filed, so keying the class off "a folder holds an item" would drop it.
    expect(screen.getByRole("table")).toHaveClass("source-list-table--foldered");
  });

  it("leaves the table unmarked with no folders, so its row geometry is unchanged", async () => {
    renderHarness([], []);
    await screen.findByRole("link", { name: "Alpha" });
    expect(screen.getByRole("table")).toHaveClass("source-list-table");
    expect(screen.getByRole("table")).not.toHaveClass("source-list-table--foldered");
  });

  it("keeps Delete on every row and adds Move to beside it", async () => {
    const { onRequestDelete } = renderHarness([]);
    await screen.findByRole("rowgroup", { name: "Folder Finance" });
    for (const name of ["Alpha", "Bravo", "Charlie"]) {
      expect(screen.getByRole("button", { name: `Move ${name}` })).toBeInTheDocument();
    }
    fireEvent.click(screen.getByRole("button", { name: "Delete Alpha" }));
    expect(onRequestDelete).toHaveBeenCalledTimes(1);
  });

  it("moves a row from the picker and by drag, and puts it back when the save fails", async () => {
    service.moveResourceToFolder.mockResolvedValue();
    renderHarness([{ itemId: "s-1", folderId: "f-1" }]);
    await screen.findByRole("rowgroup", { name: "Folder Finance" });
    fireEvent.click(screen.getByRole("button", { name: "Move Alpha" }));
    fireEvent.click(
      within(screen.getByRole("group", { name: "Move Alpha to folder" })).getByRole("button", {
        name: "Ops",
      }),
    );
    await waitFor(() =>
      expect(
        within(screen.getByRole("rowgroup", { name: "Folder Ops" })).getByRole("link", {
          name: "Alpha",
        }),
      ).toBeInTheDocument(),
    );
    expect(service.moveResourceToFolder).toHaveBeenCalledWith("source", "s-1", "f-2");

    const dt = transfer();
    fireEvent.dragStart(screen.getByRole("link", { name: "Charlie" }).closest("tr")!, {
      dataTransfer: dt,
    });
    const header = within(screen.getByRole("rowgroup", { name: "Folder Finance" })).getAllByRole(
      "row",
    )[0];
    fireEvent.drop(header, { dataTransfer: dt });
    await waitFor(() =>
      expect(service.moveResourceToFolder).toHaveBeenLastCalledWith("source", "s-3", "f-1"),
    );

    service.moveResourceToFolder.mockRejectedValue(new Error("nope"));
    fireEvent.click(screen.getByRole("button", { name: "Move Bravo" }));
    fireEvent.click(
      within(screen.getByRole("group", { name: "Move Bravo to folder" })).getByRole("button", {
        name: "Ops",
      }),
    );
    expect(await screen.findByText("Failed to move item.")).toBeInTheDocument();
    expect(
      within(screen.getByRole("rowgroup", { name: "Unfiled" })).getByRole("link", {
        name: "Bravo",
      }),
    ).toBeInTheDocument();
  });

  it("renders the plain table, with no Move to, when the user has no folders", async () => {
    renderHarness([], []);
    await screen.findByRole("link", { name: "Alpha" });
    expect(screen.getAllByRole("rowgroup")).toHaveLength(2);
    expect(screen.queryByRole("button", { name: "Move Alpha" })).not.toBeInTheDocument();
  });
});
