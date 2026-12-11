import { fireEvent, render, screen } from "@testing-library/react";

import { useFolderDrag } from "./useFolderDrag";

function Harness({ onDrop }: { onDrop: (itemId: string, folderId: string | null) => void }) {
  const drag = useFolderDrag(onDrop);
  return (
    <div>
      <div data-testid="item-a" {...drag.itemProps("a")}>
        A
      </div>
      <div
        data-testid="folder-f1"
        data-over={drag.isOver("f1")}
        data-dragging={drag.dragging}
        {...drag.targetProps("f1")}
      >
        F1
      </div>
      <div data-testid="unfiled" data-over={drag.isOver(null)} {...drag.targetProps(null)}>
        Unfiled
      </div>
    </div>
  );
}

function dataTransfer() {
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

describe("useFolderDrag", () => {
  it("marks an item draggable and drops it on a folder", () => {
    const onDrop = jest.fn();
    render(<Harness onDrop={onDrop} />);
    const item = screen.getByTestId("item-a");
    expect(item).toHaveAttribute("draggable", "true");
    const dt = dataTransfer();
    fireEvent.dragStart(item, { dataTransfer: dt });
    expect(screen.getByTestId("folder-f1")).toHaveAttribute("data-dragging", "true");
    fireEvent.dragOver(screen.getByTestId("folder-f1"), { dataTransfer: dt });
    expect(screen.getByTestId("folder-f1")).toHaveAttribute("data-over", "true");
    fireEvent.drop(screen.getByTestId("folder-f1"), { dataTransfer: dt });
    expect(onDrop).toHaveBeenCalledWith("a", "f1");
    expect(screen.getByTestId("folder-f1")).toHaveAttribute("data-over", "false");
  });

  it("drops on Unfiled with a null folder id", () => {
    const onDrop = jest.fn();
    render(<Harness onDrop={onDrop} />);
    const dt = dataTransfer();
    fireEvent.dragStart(screen.getByTestId("item-a"), { dataTransfer: dt });
    fireEvent.drop(screen.getByTestId("unfiled"), { dataTransfer: dt });
    expect(onDrop).toHaveBeenCalledWith("a", null);
  });

  it("ignores a drop when nothing from this list is being dragged", () => {
    const onDrop = jest.fn();
    render(<Harness onDrop={onDrop} />);
    fireEvent.drop(screen.getByTestId("folder-f1"), { dataTransfer: dataTransfer() });
    expect(onDrop).not.toHaveBeenCalled();
  });

  it("clears the drop state when the drag ends or leaves", () => {
    const onDrop = jest.fn();
    render(<Harness onDrop={onDrop} />);
    const dt = dataTransfer();
    fireEvent.dragStart(screen.getByTestId("item-a"), { dataTransfer: dt });
    fireEvent.dragOver(screen.getByTestId("folder-f1"), { dataTransfer: dt });
    fireEvent.dragLeave(screen.getByTestId("folder-f1"), { dataTransfer: dt });
    expect(screen.getByTestId("folder-f1")).toHaveAttribute("data-over", "false");
    fireEvent.dragEnd(screen.getByTestId("item-a"), { dataTransfer: dt });
    expect(screen.getByTestId("folder-f1")).toHaveAttribute("data-dragging", "false");
    expect(onDrop).not.toHaveBeenCalled();
  });
});
