import { useState } from "react";
import { fireEvent, render, screen } from "@testing-library/react";
import { DataGrid, VIRTUALIZATION_ROW_THRESHOLD } from "./DataGrid";
import type { ColumnDef } from "./DataGrid";

// HEL-458 design D1-D6 — row virtualization. Every fixture below uses a row
// count comfortably above `VIRTUALIZATION_ROW_THRESHOLD` (several thousand,
// per the driver brief), so an assertion here cannot be satisfied by a
// small table's precondition-guaranteed "every row is mounted" shape
// (HEL-1060) the way a table sized at/near the threshold could.
describe("DataGrid — row virtualization (HEL-458)", () => {
  const ROW_HEIGHT = 30;
  const VIEWPORT_HEIGHT = 300;
  const ROW_COUNT = 5000;

  function makeRows(n: number): Record<string, unknown>[] {
    return Array.from({ length: n }, (_, i) => ({ id: i, value: `row-${i}` }));
  }

  /** Stubs every mounted `<tr>` (other than the header row) to report
   *  `ROW_HEIGHT`, mirroring this file's existing `stubHeaderRowHeight`
   *  pattern — the pre-measurement render's estimate is corrected to this
   *  value by DataGrid's own `useLayoutEffect` (design D3). */
  function stubRowHeight(height: number) {
    jest.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(function (
      this: HTMLElement,
    ) {
      const isHeaderRow = (this.className || "").includes("ui-data-grid__header-row");
      const resolvedHeight = isHeaderRow ? 34 : height;
      return {
        height: resolvedHeight,
        width: 100,
        top: 0,
        left: 0,
        right: 100,
        bottom: resolvedHeight,
        x: 0,
        y: 0,
        toJSON: () => ({}),
      } as DOMRect;
    });
  }

  /** Stubs the scroll container's (`.ui-data-grid`) `clientHeight` and
   *  `scrollTop` — jsdom never lays out real geometry, so both are 0 unless
   *  a test stubs them (mirrors this file's existing `stubFrameHeight`
   *  pattern for `.ui-data-grid__frame`). */
  function stubScrollContainer(root: HTMLElement, clientHeight: number, scrollTop: number) {
    Object.defineProperty(root, "clientHeight", { configurable: true, value: clientHeight });
    Object.defineProperty(root, "scrollTop", { configurable: true, value: scrollTop });
  }

  afterEach(() => jest.restoreAllMocks());

  // HEL-458 evaluation-1.md Change Request #2 — AC2's sharpest interaction
  // (verified correct live by the evaluator, but previously unguarded):
  // every pre-existing pinning test used a small, bypassed table, and every
  // windowing test above used unpinned columns, so nothing would catch a
  // regression dropping `ui-data-grid__pinned-cell`/its `left` offset on a
  // WINDOWED (not just any) mounted row.
  it("REGRESSION GUARD (mutation-failable): pinned leading columns keep their sticky offsets on mounted rows at a deep scroll position", () => {
    stubRowHeight(ROW_HEIGHT);
    const rows = makeRows(ROW_COUNT).map((r) => ({ ...r, extra: "x" }));
    const columns: ColumnDef[] = [{ key: "id" }, { key: "value" }, { key: "extra" }];
    const { container } = render(
      <DataGrid variant="full" rows={rows} columns={columns} pinnedColumns={["id", "value"]} />,
    );
    const scroller = container.querySelector(".ui-data-grid") as HTMLElement;
    stubScrollContainer(scroller, VIEWPORT_HEIGHT, ROW_HEIGHT * 2500);
    fireEvent.scroll(scroller);

    const headerCells = Array.from(
      container.querySelectorAll("thead tr.ui-data-grid__header-row th"),
    );
    const headerOffsets = headerCells
      .filter((th) => th.classList.contains("ui-data-grid__pinned-cell"))
      .map((th) => (th as HTMLElement).style.left);
    expect(headerOffsets).toEqual(["0px", "160px"]);

    const mountedDataRows = Array.from(
      container.querySelectorAll("tbody tr:not([aria-hidden])"),
    ) as HTMLElement[];
    expect(mountedDataRows.length).toBeGreaterThan(0);
    for (const row of mountedDataRows) {
      const cells = Array.from(row.querySelectorAll("td"));
      const pinnedCells = cells.filter((td) => td.classList.contains("ui-data-grid__pinned-cell"));
      expect(pinnedCells).toHaveLength(2);
      expect(pinnedCells.map((td) => td.style.left)).toEqual(headerOffsets);
    }
  });
});

describe("DataGrid — small-table virtualization bypass (HEL-458 AC3)", () => {
  afterEach(() => jest.restoreAllMocks());

  it("renders every row with no windowing state engaged at the threshold row count", () => {
    const rows = Array.from({ length: VIRTUALIZATION_ROW_THRESHOLD }, (_, i) => ({ id: i }));
    const { container } = render(<DataGrid variant="full" rows={rows} columns={[{ key: "id" }]} />);
    const mountedDataRows = container.querySelectorAll("tbody tr:not([aria-hidden])");
    expect(mountedDataRows.length).toBe(VIRTUALIZATION_ROW_THRESHOLD);
    expect(container.querySelector('tbody tr[aria-hidden="true"]')).toBeNull();
  });

  it("still exposes the header-inclusive aria-rowcount below the virtualization threshold, with no spacers to hide", () => {
    const rows = Array.from({ length: 3 }, (_, i) => ({ id: i }));
    const { container } = render(<DataGrid variant="full" rows={rows} columns={[{ key: "id" }]} />);
    const table = container.querySelector("table") as HTMLElement;
    expect(table).toHaveAttribute("aria-rowcount", "4");
    const dataRows = Array.from(container.querySelectorAll("tbody tr")) as HTMLElement[];
    expect(dataRows.map((r) => r.getAttribute("aria-rowindex"))).toEqual(["2", "3", "4"]);
  });

  it("REGRESSION GUARD (mutation-failable): one row above the threshold DOES engage windowing (the exact boundary)", () => {
    const rows = Array.from({ length: VIRTUALIZATION_ROW_THRESHOLD + 1 }, (_, i) => ({ id: i }));
    jest.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(function (
      this: HTMLElement,
    ) {
      const isHeaderRow = (this.className || "").includes("ui-data-grid__header-row");
      const height = isHeaderRow ? 34 : 30;
      return {
        height,
        width: 100,
        top: 0,
        left: 0,
        right: 100,
        bottom: height,
        x: 0,
        y: 0,
        toJSON: () => ({}),
      } as DOMRect;
    });
    const { container } = render(<DataGrid variant="full" rows={rows} columns={[{ key: "id" }]} />);
    const mountedDataRows = container.querySelectorAll("tbody tr:not([aria-hidden])");
    expect(mountedDataRows.length).toBeLessThan(rows.length);
  });
});

// HEL-1080 tasks.md 2.1/2.2 (design.md Decision 0) — default-off gridMode.
describe("DataGrid gridMode (HEL-1080)", () => {
  const columns: ColumnDef[] = [{ key: "a" }, { key: "b" }];
  const rows = [
    { a: "r0a", b: "r0b" },
    { a: "r1a", b: "r1b" },
    { a: "r2a", b: "r2b" },
  ];

  it("renders role=grid/row/gridcell and roving tabindex when gridMode is true", () => {
    const { container } = render(
      <DataGrid
        variant="preview"
        rows={rows}
        columns={columns}
        gridMode
        rowId={(row) => row.a as string}
        activeCell={{ rowId: "r1a", columnKey: "b" }}
        onActiveCellChange={() => {}}
      />,
    );
    const table = container.querySelector("table");
    expect(table).toHaveAttribute("role", "grid");
    expect(container.querySelectorAll('tbody tr[role="row"]')).toHaveLength(3);
    const cells = container.querySelectorAll('td[role="gridcell"]');
    expect(cells).toHaveLength(6);
    const zeroTabIndexCells = Array.from(cells).filter((c) => c.getAttribute("tabindex") === "0");
    expect(zeroTabIndexCells).toHaveLength(1);
    Array.from(cells)
      .filter((c) => c !== zeroTabIndexCells[0])
      .forEach((c) => expect(c).toHaveAttribute("tabindex", "-1"));
  });

  it("ArrowDown/ArrowUp/ArrowLeft/ArrowRight report the next cell, clamped at boundaries (no wrap)", () => {
    const onActiveCellChange = jest.fn();
    const { container, rerender } = render(
      <DataGrid
        variant="preview"
        rows={rows}
        columns={columns}
        gridMode
        rowId={(row) => row.a as string}
        activeCell={{ rowId: "r0a", columnKey: "a" }}
        onActiveCellChange={onActiveCellChange}
      />,
    );
    const table = container.querySelector("table") as HTMLTableElement;

    fireEvent.keyDown(table, { key: "ArrowDown" });
    expect(onActiveCellChange).toHaveBeenLastCalledWith({ rowId: "r1a", columnKey: "a" });

    fireEvent.keyDown(table, { key: "ArrowRight" });
    expect(onActiveCellChange).toHaveBeenLastCalledWith({ rowId: "r0a", columnKey: "b" });

    // Boundary: ArrowUp on the first row holds in place (no wrap).
    fireEvent.keyDown(table, { key: "ArrowUp" });
    expect(onActiveCellChange).toHaveBeenLastCalledWith({ rowId: "r0a", columnKey: "a" });

    // Boundary: ArrowDown on the last row holds in place (no wrap).
    rerender(
      <DataGrid
        variant="preview"
        rows={rows}
        columns={columns}
        gridMode
        rowId={(row) => row.a as string}
        activeCell={{ rowId: "r2a", columnKey: "a" }}
        onActiveCellChange={onActiveCellChange}
      />,
    );
    fireEvent.keyDown(table, { key: "ArrowDown" });
    expect(onActiveCellChange).toHaveBeenLastCalledWith({ rowId: "r2a", columnKey: "a" });
  });

  // HEL-1080 skeptic-final-1.md CR2: a controlled wrapper (mirrors how every real gridMode
  // consumer actually owns `activeCell` state) — the bare, uncontrolled `DataGrid` calls in the
  // tests above only prove `onActiveCellChange` is CALLED with the right next cell, never that
  // real DOM focus follows the roving tabindex. This test drives the full controlled loop.
  function ControlledGrid() {
    const [activeCell, setActiveCell] = useState<{ rowId: string; columnKey: string } | null>({
      rowId: "r0a",
      columnKey: "a",
    });
    return (
      <DataGrid
        variant="preview"
        rows={rows}
        columns={columns}
        gridMode
        rowId={(row) => row.a as string}
        activeCell={activeCell}
        onActiveCellChange={setActiveCell}
      />
    );
  }

  it("real DOM focus follows the roving tabindex on arrow-key navigation (not just component state)", () => {
    const { container } = render(<ControlledGrid />);
    const firstCell = container.querySelector('td[data-grid-row-id="r0a"]') as HTMLElement;
    firstCell.focus();
    expect(document.activeElement).toBe(firstCell);

    fireEvent.keyDown(container.querySelector("table")!, { key: "ArrowDown" });

    const secondCell = container.querySelector('td[data-grid-row-id="r1a"]') as HTMLElement;
    expect(document.activeElement).toBe(secondCell);
    expect(document.activeElement).not.toBe(firstCell);
  });

  it("does NOT steal page focus when activeCell changes while focus is outside the grid (initial default)", () => {
    const { container, rerender } = render(
      <DataGrid
        variant="preview"
        rows={rows}
        columns={columns}
        gridMode
        rowId={(row) => row.a as string}
        activeCell={null}
        onActiveCellChange={() => {}}
      />,
    );
    // Focus is elsewhere on the page (nothing inside the grid) when `activeCell` is first set —
    // mirrors a caller defaulting `activeCell` to the first cell once rows load.
    const outside = document.createElement("button");
    document.body.appendChild(outside);
    outside.focus();
    expect(document.activeElement).toBe(outside);

    rerender(
      <DataGrid
        variant="preview"
        rows={rows}
        columns={columns}
        gridMode
        rowId={(row) => row.a as string}
        activeCell={{ rowId: "r0a", columnKey: "a" }}
        onActiveCellChange={() => {}}
      />,
    );

    expect(document.activeElement).toBe(outside);
    expect(container.contains(document.activeElement)).toBe(false);
    outside.remove();
  });
});

// HEL-1579: a column may carry a secondary mono "type" label after its header text.
describe("DataGrid column headerType", () => {
  it("renders the type after the header name, and nothing extra when it is absent", () => {
    render(
      <DataGrid
        variant="preview"
        rows={[{ a: 1, b: "x" }]}
        columns={[
          { key: "a", header: "a", headerType: "integer" },
          { key: "b", header: "b" },
        ]}
      />,
    );
    const headers = screen.getAllByRole("columnheader");
    expect(headers[0]).toHaveTextContent("ainteger");
    expect(headers[0].querySelector(".ui-data-grid__th-type")).toHaveTextContent("integer");
    expect(headers[1].querySelector(".ui-data-grid__th-type")).toBeNull();
  });
});
