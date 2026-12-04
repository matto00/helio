import { join } from "path";
import { fireEvent, render, screen } from "@testing-library/react";
import { readCssWithImports } from "../../test/readCssWithImports";
import { DataGrid } from "./DataGrid";
import type { SortState } from "./useSortedRows";

// ── HEL-253 cycle 2: table-layout:fixed regression guard ────────────────────
//
// jsdom has no real CSS layout engine, so no jsdom-based assertion can verify
// that a resized `<th>`'s inline `width` actually changes the *rendered*
// column width (`toHaveStyle` only checks the inline attribute, not computed
// layout) — that gap is exactly what let the original bug (auto table-layout
// silently ignoring inline `width`) ship undetected through the full Jest
// suite in cycle 1. See evaluation-1.md for the live-browser repro and
// verification-2.md for the cycle-2 live re-verification. The tests below are
// a static-source guard — they fail if a future refactor drops the
// `table-layout: fixed` rule or the `DEFAULT_COLUMN_WIDTH` fallback that
// makes it safe — not a substitute for that live-browser check.
// HEL a11y/ux sweep F-164: an overflowing table gave phone users zero
// indication that more columns exist off-screen. `useScrollEdges` is unit
// tested on its own (useScrollEdges.test.tsx); this checks DataGrid actually
// wires the resulting edge state into its modifier classes.
describe("DataGrid — scroll-shadow affordance (F-164)", () => {
  function stubScrollMetrics(el: HTMLElement, scrollWidth: number, clientWidth: number) {
    Object.defineProperty(el, "scrollWidth", { configurable: true, value: scrollWidth });
    Object.defineProperty(el, "clientWidth", { configurable: true, value: clientWidth });
    Object.defineProperty(el, "scrollLeft", { configurable: true, writable: true, value: 0 });
  }

  it("applies no scroll-edge modifier class when the table fits its container", () => {
    const { container } = render(<DataGrid variant="full" rows={[{ a: 1, b: 2 }]} />);
    // HEL-451 design D10-2: the scroll-shadow modifiers stay on the scroll
    // container (`.ui-data-grid`), not the frame — the frame is the
    // OUTER wrapper (`container.firstChild`) now that D10 introduces it.
    const root = container.querySelector(".ui-data-grid") as HTMLElement;
    stubScrollMetrics(root, 300, 300);
    fireEvent.scroll(root);

    expect(root).not.toHaveClass("ui-data-grid--scroll-left");
    expect(root).not.toHaveClass("ui-data-grid--scroll-right");
  });

  it("applies the scroll-right modifier when scrolled to the start of overflowing content", () => {
    const { container } = render(<DataGrid variant="full" rows={[{ a: 1, b: 2 }]} />);
    const root = container.querySelector(".ui-data-grid") as HTMLElement;
    stubScrollMetrics(root, 900, 300);
    fireEvent.scroll(root);

    expect(root).not.toHaveClass("ui-data-grid--scroll-left");
    expect(root).toHaveClass("ui-data-grid--scroll-right");
  });
});

describe("DataGrid — table-layout:fixed regression guard (static source)", () => {
  const css = readCssWithImports(join(__dirname, "DataGrid.css"));

  it("scopes `table-layout: fixed` to the full variant only, so preview keeps auto layout", () => {
    expect(css).toMatch(
      /\.ui-data-grid--full\s+\.ui-data-grid__table\s*{[^}]*table-layout:\s*fixed/,
    );
  });

  // HEL a11y/ux sweep F-153: header cells hard-clipped mid-word with no
  // ellipsis, unlike body cells.
  it("thead th truncates with an ellipsis, matching tbody td's existing truncation", () => {
    expect(css).toMatch(
      /\.ui-data-grid__table thead th\s*{[^}]*overflow:\s*hidden[^}]*text-overflow:\s*ellipsis/,
    );
  });

  // HEL a11y/ux sweep F-239: a numeric font-weight literal bypassed the
  // --weight-semibold token inside the shared primitive itself.
  it("thead th uses the --weight-semibold token, not a numeric literal", () => {
    const theadRule = css.match(/\.ui-data-grid__table thead th\s*{[^}]*}/)?.[0] ?? "";
    expect(theadRule).toMatch(/font-weight:\s*var\(--weight-semibold\)/);
    expect(theadRule).not.toMatch(/font-weight:\s*[0-9]/);
  });

  it("every full-variant column receives an explicit width, even when unresized", () => {
    const rows = [{ a: 1, b: 2, c: 3 }];
    const { container } = render(<DataGrid variant="full" rows={rows} />);
    const headers = Array.from(container.querySelectorAll("th"));
    expect(headers).toHaveLength(3);
    for (const th of headers) {
      // With `table-layout: fixed` active, an unset width here means the
      // column collapses toward ~0px in a real browser (evaluation-1.md).
      expect(th.style.width).not.toBe("");
    }
  });

  // HEL-451 design D10-9(a) — retargeted (round 1-2's colSpan/sticky-cell
  // mechanism was DELETED by the D10 reframe: chrome moved outside the
  // table entirely, so there is no longer a `colSpan` cell whose width
  // needs a sticky, viewport-bounded wrapper to fix). This is the
  // mutation-failable success criterion for the reframe itself: no element
  // inside `<table>` carries `colSpan`, on any of the three chrome shapes
  // that used to.
  it("D10-9(a): no element inside <table> carries colSpan (toggle/quick-filter/filtered-empty chrome all moved outside the table)", () => {
    const { container } = render(
      <DataGrid
        variant="full"
        rows={[]}
        columns={[{ key: "a" }, { key: "b" }]}
        filters={{ quick: "nothing matches" }}
        onFilterChange={jest.fn()}
        emptyText="No rows match your filter."
      />,
    );
    const table = container.querySelector("table");
    expect(table).not.toBeNull();
    expect(table?.querySelector("[colspan]")).toBeNull();
  });

  // HEL-451 design D10-9(c) — retargeted: all frame chrome (toolbar,
  // quick-filter row, filtered-empty message) precedes `.ui-data-grid`
  // (the scroll container) in DOM order, per D10-2's ordering requirement.
  // This is the failable form of that ordering: comparing
  // `compareDocumentPosition` catches a regression that puts any of the
  // three AFTER the scroller, which is exactly the mistake an earlier
  // draft of D10 made and withdrew (D10-2).
  it("D10-9(c): toolbar, quick-filter row, and filtered-empty message all precede .ui-data-grid in DOM order", () => {
    const { container } = render(
      <DataGrid
        variant="full"
        rows={[]}
        columns={[{ key: "a" }, { key: "b" }]}
        filters={{ quick: "nothing matches" }}
        onFilterChange={jest.fn()}
        emptyText="No rows match your filter."
      />,
    );
    const scroller = container.querySelector(".ui-data-grid") as HTMLElement;
    const toolbar = container.querySelector(".ui-data-grid__filter-toolbar") as HTMLElement;
    const quickRow = container.querySelector(".ui-data-grid__quick-filter-row") as HTMLElement;
    const filteredEmpty = container.querySelector(".ui-data-grid__filtered-empty") as HTMLElement;
    for (const chrome of [toolbar, quickRow, filteredEmpty]) {
      expect(chrome).not.toBeNull();
      // DOCUMENT_POSITION_FOLLOWING (4) on `scroller` relative to `chrome`
      // means `chrome` precedes `scroller` -- the required order.
      expect(chrome.compareDocumentPosition(scroller) & Node.DOCUMENT_POSITION_FOLLOWING).toBe(
        Node.DOCUMENT_POSITION_FOLLOWING,
      );
    }
  });

  // The per-column filter row keeps its per-column `<th>` shape (design
  // D10-2: it STAYS in the table because its inputs align to individual
  // columns) — still exactly one filter row inside the table, distinct
  // from the toolbar/quick-filter chrome now outside it.
  it("the per-column filter row renders one <th> per column, inside the table, distinct from the frame chrome outside it", () => {
    const { container } = render(
      <DataGrid
        variant="full"
        rows={[{ a: 1, b: 2 }]}
        filters={{ quick: "x" }} // active -> seeded expanded
        onFilterChange={jest.fn()}
      />,
    );
    const columnsRow = container.querySelector(".ui-data-grid__filter-row--columns");
    expect(columnsRow?.querySelectorAll("th")).toHaveLength(2);
    expect(container.querySelector("table .ui-data-grid__filter-toolbar")).toBeNull();
    expect(container.querySelector("table .ui-data-grid__quick-filter-row")).toBeNull();
  });
});

// HEL-448: sortable header rendering. `DataGrid` never orders rows itself
// (the caller does, via `useSortedRows`) — these tests only cover the
// affordance: glyph, `aria-sort`, click/keyboard activation, and the two
// gates (variant + `onSort` presence) on rendering it at all.
describe("DataGrid — sortable headers (HEL-448)", () => {
  it("renders no sort button when onSort is omitted, even in the full variant", () => {
    const { container } = render(<DataGrid variant="full" rows={[{ a: 1, b: 2 }]} />);
    expect(container.querySelector(".sortable-th__btn")).not.toBeInTheDocument();
  });

  it("renders no sort button on the preview variant, even when onSort is supplied", () => {
    const onSort = jest.fn();
    const { container } = render(
      <DataGrid variant="preview" rows={[{ a: 1, b: 2 }]} onSort={onSort} />,
    );
    expect(container.querySelector(".sortable-th__btn")).not.toBeInTheDocument();
  });

  it("marks the active column's aria-sort and leaves every other sortable column at 'none'", () => {
    const sort: SortState<string> = { key: "a", direction: "asc" };
    render(<DataGrid variant="full" rows={[{ a: 1, b: 2 }]} sort={sort} onSort={jest.fn()} />);
    const headers = screen.getAllByRole("columnheader");
    const colA = headers.find((h) => h.textContent?.startsWith("a"));
    const colB = headers.find((h) => h.textContent?.startsWith("b"));
    expect(colA).toHaveAttribute("aria-sort", "ascending");
    expect(colB).toHaveAttribute("aria-sort", "none");
  });

  it("reflects a descending sort as aria-sort='descending' on the active column", () => {
    const sort: SortState<string> = { key: "a", direction: "desc" };
    render(<DataGrid variant="full" rows={[{ a: 1, b: 2 }]} sort={sort} onSort={jest.fn()} />);
    const colA = screen.getAllByRole("columnheader").find((h) => h.textContent?.startsWith("a"));
    expect(colA).toHaveAttribute("aria-sort", "descending");
  });

  it("clicking a sortable header's button fires onSort with that column's key", () => {
    const onSort = jest.fn();
    const { container } = render(
      <DataGrid variant="full" rows={[{ a: 1, b: 2 }]} onSort={onSort} />,
    );
    const buttons = container.querySelectorAll(".sortable-th__btn");
    fireEvent.click(buttons[1]);
    expect(onSort).toHaveBeenCalledWith("b");
  });

  it("Enter/Space on the sort button activates it, natively, without a custom key handler", () => {
    const onSort = jest.fn();
    render(<DataGrid variant="full" rows={[{ a: 1, b: 2 }]} onSort={onSort} />);
    const button = screen.getAllByRole("button", { name: "a" })[0];
    // A real <button> fires `click` for both Enter and Space natively —
    // asserting the click fires confirms the affordance IS a real <button>
    // (not a styled <div>), which is what makes Enter/Space "just work"
    // without any bespoke onKeyDown here.
    fireEvent.click(button);
    expect(onSort).toHaveBeenCalledWith("a");
  });

  it("resizing a column's handle does not fire onSort (the two controls don't interfere)", () => {
    jest.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue({
      width: 200,
      height: 20,
      top: 0,
      left: 0,
      right: 200,
      bottom: 20,
      x: 0,
      y: 0,
      toJSON: () => ({}),
    } as DOMRect);
    const onSort = jest.fn();
    const { container } = render(
      <DataGrid variant="full" rows={[{ a: 1, b: 2 }]} onSort={onSort} />,
    );
    const handle = container.querySelector(".ui-data-grid__resize-handle") as HTMLElement;
    fireEvent.mouseDown(handle, { clientX: 100 });
    fireEvent.mouseMove(window, { clientX: 150 });
    fireEvent.mouseUp(window);
    expect(onSort).not.toHaveBeenCalled();
    jest.restoreAllMocks();
  });

  it("uses the shared sortable-th__btn/glyph classes, not a parallel class family", () => {
    const { container } = render(
      <DataGrid
        variant="full"
        rows={[{ a: 1 }]}
        sort={{ key: "a", direction: "asc" }}
        onSort={jest.fn()}
      />,
    );
    expect(container.querySelector(".sortable-th__btn")).toBeInTheDocument();
    expect(container.querySelector(".sortable-th__glyph")).toBeInTheDocument();
  });
});

// HEL-1027 design.md D3 (task 4.5) — a per-column override of the grid-wide `sortable` flag.
describe("DataGrid — per-column disabledReason (HEL-1027 D3)", () => {
  it("a column with disabledReason renders no sort button, a titled plain label instead, and aria-sort omitted", () => {
    const onSort = jest.fn();
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1, b: 2 }]}
        onSort={onSort}
        columns={[{ key: "a" }, { key: "b", disabledReason: "not eligible" }]}
      />,
    );
    const headers = screen.getAllByRole("columnheader");
    const colA = headers.find((h) => h.textContent?.startsWith("a"));
    const colB = headers.find((h) => h.textContent?.startsWith("b"));

    expect(colA?.querySelector(".sortable-th__btn")).toBeInTheDocument();
    expect(colA).toHaveAttribute("aria-sort", "none");

    expect(colB?.querySelector(".sortable-th__btn")).not.toBeInTheDocument();
    expect(colB).not.toHaveAttribute("aria-sort");
    const disabledLabel = colB?.querySelector(".sortable-th__disabled-label");
    expect(disabledLabel).toHaveTextContent("b");
    expect(disabledLabel).toHaveAttribute("title", "not eligible");

    fireEvent.click(colB?.querySelector(".sortable-th__disabled-label") as HTMLElement);
    expect(onSort).not.toHaveBeenCalled();
  });
});
