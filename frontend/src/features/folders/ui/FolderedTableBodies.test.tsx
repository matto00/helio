import { fireEvent, render, screen } from "@testing-library/react";

import { FolderedTableBodies } from "./FolderedTableBodies";
import type { ResourceFoldersController } from "./useResourceFolders";

// HEL-2078: every row under a header or an item that spans the whole table (a folder's error message, an item's "Move
// to" picker and an item's failed-move message) is pinned to the scroller's visible width, so it is on screen at 390 px
// without a sideways scroll. jsdom has no layout, so this guards the markup the pinning CSS hangs on; the measured
// positions are in e2e/hel2078-move-picker-pinned.spec.ts.

function controller(overrides: Partial<ResourceFoldersController> = {}): ResourceFoldersController {
  return {
    kind: "source",
    folders: [{ id: "f1", name: "Finance", collapsed: false, createdAt: "2026-12-01T00:00:00Z" }],
    status: "succeeded",
    error: null,
    folderOf: () => null,
    createFolder: jest.fn(),
    renameFolder: jest.fn(),
    deleteFolder: jest.fn(),
    setCollapsed: jest.fn(),
    move: jest.fn(),
    actionError: null,
    clearActionError: jest.fn(),
    ...overrides,
  } as unknown as ResourceFoldersController;
}

function renderTable(state: ResourceFoldersController) {
  return render(
    <table>
      <FolderedTableBodies
        folderState={state}
        rows={[{ id: "s1", name: "Orders" }]}
        colSpan={3}
        itemNoun="sources"
        renderRow={(item, row) => (
          <tr>
            <td>
              <button type="button" onClick={row.startMove}>{`Move ${item.name}`}</button>
            </td>
          </tr>
        )}
      />
    </table>,
  );
}

function pinnedAncestor(el: HTMLElement) {
  const pin = el.closest(".folder-table__pin");
  expect(pin).not.toBeNull();
  expect(pin).toHaveClass("folder-table__pin--extra");
  expect(pin!.parentElement).toHaveClass("folder-table__header-cell");
  expect(pin!.closest("tr")).toHaveClass("folder-table__extra-row");
}

describe("FolderedTableBodies pinned rows", () => {
  it("pins an item's Move to picker row", () => {
    renderTable(controller());
    fireEvent.click(screen.getByRole("button", { name: "Move Orders" }));
    pinnedAncestor(screen.getByRole("group", { name: "Move Orders to folder" }));
  });

  it("pins an item's failed-move message row", () => {
    renderTable(controller({ actionError: { itemId: "s1", message: "Could not move" } }));
    pinnedAncestor(screen.getByText("Could not move"));
  });

  it("pins a folder's message row", () => {
    renderTable(controller({ actionError: { itemId: "f1", message: "Could not save" } }));
    pinnedAncestor(screen.getByText("Could not save"));
  });

  it("no longer uses the unpinned extra cell", () => {
    const { container } = renderTable(controller());
    fireEvent.click(screen.getByRole("button", { name: "Move Orders" }));
    expect(container.querySelector(".folder-table__extra-cell")).toBeNull();
  });
});
