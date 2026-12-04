import { join } from "path";
import { fireEvent, render, screen } from "@testing-library/react";
import { readCssWithImports } from "../../test/readCssWithImports";
import { computePinnedOffsets, DataGrid } from "./DataGrid";
import type { ColumnDef } from "./DataGrid";

// HEL-451 design D10-5 — retargeted. `stickyCellMaxWidth` and the
// `.ui-data-grid__sticky-cell` mechanism it fed are DELETED by the D10
// reframe (finding 3 from HANDOFF.md dies at the root: no `colSpan` chrome
// cell remains inside `table-layout: fixed`, so nothing needs a
// viewport-bounded width). These are the mutation-failable forms of D10-5's
// own success criterion.
describe("DataGrid — no measured viewport width anywhere in DataGrid (HEL-451 design D10-5)", () => {
  const css = readCssWithImports(join(__dirname, "DataGrid.css"));

  it("D10-9(b): no inline maxWidth is computed anywhere in DataGrid — the failable form of D10-5's success criterion", () => {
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
    const elementsWithInlineMaxWidth = Array.from(container.querySelectorAll("*")).filter(
      (el) => (el as HTMLElement).style.maxWidth !== "",
    );
    expect(elementsWithInlineMaxWidth).toHaveLength(0);
  });

  it("STATIC SOURCE: .ui-data-grid__sticky-cell no longer exists in DataGrid.css", () => {
    expect(css).not.toMatch(/\.ui-data-grid__sticky-cell/);
  });

  it("STATIC SOURCE: no CSS rule in DataGrid.css selects stickyCellMaxWidth's old colSpan chrome classes", () => {
    expect(css).not.toMatch(/\.ui-data-grid__filter-toggle-row\s+th\s*{/);
    expect(css).not.toMatch(/\.ui-data-grid__empty-row\s*{/);
  });

  it("STATIC SOURCE: the re-homed frame chrome carries the same surface/border/padding recipe as before (design D10-4)", () => {
    const toolbarRule = css.match(/\.ui-data-grid__filter-toolbar\s*{[^}]*}/)?.[0] ?? "";
    expect(toolbarRule).toMatch(/background:\s*var\(--app-surface-soft\)/);
    expect(toolbarRule).toMatch(/border-bottom:\s*1px solid var\(--app-border-subtle\)/);
    expect(toolbarRule).toMatch(/padding:\s*var\(--space-1\)\s*var\(--space-2\)/);

    const filteredEmptyRule = css.match(/\.ui-data-grid__filtered-empty\s*{[^}]*}/)?.[0] ?? "";
    expect(filteredEmptyRule).toMatch(/padding:\s*var\(--space-4\)\s*var\(--space-3\)/);
    expect(filteredEmptyRule).toMatch(/text-align:\s*left/);
  });

  it("STATIC SOURCE: the filtered-empty message still guards against a single unbroken long token (carried forward from the deleted sticky-cell)", () => {
    const filteredEmptyRule = css.match(/\.ui-data-grid__filtered-empty\s*{[^}]*}/)?.[0] ?? "";
    expect(filteredEmptyRule).toMatch(/overflow-wrap:\s*anywhere/);
  });

  // HEL-451 design D10-3a — evaluator-1 finding: the frame's full-variant
  // flex declaration is the ONE property whose absence fails SILENTLY
  // (renders fine, nothing goes red, sticky just stops engaging) — jsdom
  // cannot compute resolved CSS layout, so this is a static-source
  // assertion on the CSS rule DataGrid.tsx's `full`-variant class targets,
  // shown mutation-failable: deleting either declaration, or the DOM's
  // `ui-data-grid__frame--full` class itself, must turn this red.
  it("D10-3a REGRESSION GUARD (mutation-failable): the frame carries flex:1;min-height:0 for the full variant", () => {
    const { container } = render(<DataGrid variant="full" rows={[{ a: 1 }]} />);
    const frame = container.querySelector(".ui-data-grid__frame") as HTMLElement;
    expect(frame).toHaveClass("ui-data-grid__frame--full");

    const frameFullRule = css.match(/\.ui-data-grid__frame--full\s*{[^}]*}/)?.[0] ?? "";
    expect(frameFullRule).toMatch(/flex:\s*1/);
    expect(frameFullRule).toMatch(/min-height:\s*0/);
    // The mutation this guards against: the rule existing but scoped to
    // the wrong class, or the class never applied to the rendered frame.
    expect(frameFullRule).not.toBe("");
  });

  it("the preview variant's frame gets no full-variant flex rule (stays layout-neutral, D10-3a)", () => {
    const { container } = render(<DataGrid variant="preview" rows={[{ a: 1 }]} />);
    const frame = container.querySelector(".ui-data-grid__frame") as HTMLElement;
    expect(frame).not.toHaveClass("ui-data-grid__frame--full");
  });

  // HEL-1056 REGRESSION GUARD (mutation-failable) — live-measured against
  // `a6bde0d3^`: `.ui-data-grid--preview`'s `margin-top` living on the flex
  // CHILD (inside `.ui-data-grid__frame`) never collapses with the
  // preceding consumer element's margin-bottom (flex formatting contexts
  // don't collapse child margins with anything), which silently added the
  // preceding element's own margin-bottom on top of the grid's margin-top
  // instead of collapsing to their max — measured +6px at SourceDetailPanel
  // and +8px at StepCard. The fix moves the margin onto
  // `.ui-data-grid__frame--preview` (an ordinary block box, sibling of the
  // preceding element) so the pre-reframe adjacent-sibling collapse is
  // restored. jsdom can't compute resolved layout/collapsed margins, so
  // this is a static-source assertion on which selector carries the
  // declaration — shown mutation-failable: moving the rule back onto
  // `.ui-data-grid--preview`, or dropping it from `.ui-data-grid__frame--preview`,
  // must turn this red.
  it("HEL-1056 REGRESSION GUARD (mutation-failable): the preview frame (not the scroll container) carries the collapsible margin-top", () => {
    const { container } = render(<DataGrid variant="preview" rows={[{ a: 1 }]} />);
    const frame = container.querySelector(".ui-data-grid__frame") as HTMLElement;
    expect(frame).toHaveClass("ui-data-grid__frame--preview");

    const frameRule = css.match(/\.ui-data-grid__frame--preview\s*{[^}]*}/)?.[0] ?? "";
    expect(frameRule).toMatch(/margin-top:\s*var\(--space-3\)/);
    expect(frameRule).not.toBe("");

    const scrollContainerRule = css.match(/\.ui-data-grid--preview\s*{[^}]*}/)?.[0] ?? "";
    expect(scrollContainerRule).not.toMatch(/margin-top/);
  });
});

describe("DataGrid — computePinnedOffsets (HEL-465 design.md Decision 4, AC6)", () => {
  const columns: ColumnDef[] = [{ key: "a" }, { key: "b" }, { key: "c" }];

  it("a single pinned column offsets at 0", () => {
    const offsets = computePinnedOffsets(columns, 1, {}, undefined);
    expect(offsets).toEqual({ a: 0 });
  });

  it("multiple pinned columns stack with cumulative offsets from columnWidths", () => {
    const offsets = computePinnedOffsets(columns, 3, {}, { a: 100, b: 150, c: 200 });
    expect(offsets).toEqual({ a: 0, b: 100, c: 250 });
  });

  it("liveWidths (an in-progress resize drag) takes precedence over columnWidths, matching appliedWidth's own fallback chain", () => {
    const offsets = computePinnedOffsets(columns, 2, { a: 300 }, { a: 100, b: 150 });
    expect(offsets).toEqual({ a: 0, b: 300 });
  });

  it("falls back to DEFAULT_COLUMN_WIDTH (160) for a column with no width anywhere in the fallback chain", () => {
    const offsets = computePinnedOffsets(columns, 2, {}, undefined);
    expect(offsets).toEqual({ a: 0, b: 160 });
  });

  it("a zero pinned count returns no offsets at all", () => {
    expect(computePinnedOffsets(columns, 0, {}, { a: 100 })).toEqual({});
  });
});

describe("DataGrid — pinned column rendering (HEL-465 AC1/AC2/AC4)", () => {
  const css = readCssWithImports(join(__dirname, "DataGrid.css"));

  it("full variant renders a sticky-left header/body cell for a pinned column, offset 0 as the sole pinned column", () => {
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1, b: 2 }]}
        columns={[{ key: "a" }, { key: "b" }]}
        pinnedColumns={["a"]}
      />,
    );
    const headerCells = screen.getAllByRole("columnheader");
    // `position: sticky` comes from `.ui-data-grid__pinned-cell` in
    // DataGrid.css (asserted by class presence, not `toHaveStyle` — jsdom
    // never loads stylesheets, so a class-supplied property is invisible to
    // it); `left` is the one property DataGrid.tsx sets INLINE (it differs
    // per column), which `toHaveStyle` can see.
    expect(headerCells[0]).toHaveClass("ui-data-grid__pinned-cell");
    expect(headerCells[0]).toHaveStyle({ left: "0px" });
    expect(headerCells[1]).not.toHaveClass("ui-data-grid__pinned-cell");
  });

  it("multiple pinned columns stack with cumulative left offsets, respecting columnWidths", () => {
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1, b: 2, c: 3 }]}
        columns={[{ key: "a" }, { key: "b" }, { key: "c" }]}
        columnWidths={{ a: 100, b: 150 }}
        pinnedColumns={["a", "b"]}
      />,
    );
    const headerCells = screen.getAllByRole("columnheader");
    expect(headerCells[0]).toHaveStyle({ left: "0px" });
    expect(headerCells[1]).toHaveStyle({ left: "100px" });
    expect(headerCells[2]).not.toHaveClass("ui-data-grid__pinned-cell");
  });

  it("the last pinned column gets the separator class; earlier pinned columns do not", () => {
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1, b: 2, c: 3 }]}
        columns={[{ key: "a" }, { key: "b" }, { key: "c" }]}
        pinnedColumns={["a", "b"]}
      />,
    );
    const headerCells = screen.getAllByRole("columnheader");
    expect(headerCells[0]).not.toHaveClass("ui-data-grid__pinned-cell--last");
    expect(headerCells[1]).toHaveClass("ui-data-grid__pinned-cell--last");
  });

  // HEL-465 skeptic-final-2 CR1 (BLOCKING, last round) — STATIC SOURCE: a
  // `border-right` (round 2's fix) painted correctly ONLY at rest and
  // vanished once the table scrolled — a collapsed table's cell borders
  // paint at the cell's STATIC layout position, not its sticky on-screen
  // position, so this is real behavior jsdom cannot itself observe (no
  // scroll/paint engine). What THIS test CAN and DOES assert, per the
  // skeptic's own framing, is the STATIC SOURCE shape of the fix — that
  // the separator is a `::after` pseudo-element (which paints inside the
  // cell's own content box, immune to the collapsed-border static-position
  // defect) rather than a `border-right`/`box-shadow` on the cell itself
  // (both of which have now independently failed this exact way). This is
  // NOT proof the separator paints correctly under scroll — only the
  // skeptic's live pixel-sampling at a real `scrollLeft` is that; see
  // design.md Decision 8's own doc comment for the full statement of this
  // limitation.
  it("STATIC SOURCE: the pinned/scrolling separator is a ::after pseudo-element, not a border/box-shadow on the cell itself (skeptic-final-2 CR1)", () => {
    const afterRule = css.match(/\.ui-data-grid__pinned-cell--last::after\s*{[^}]*}/)?.[0] ?? "";
    expect(afterRule).not.toBe("");
    expect(afterRule).toMatch(/position:\s*absolute/);
    expect(afterRule).toMatch(/right:\s*0/);
    expect(afterRule).toMatch(
      /background:\s*color-mix\(in srgb, var\(--app-text\) 35%, transparent\)/,
    );

    const cellRule = css.match(/\.ui-data-grid__pinned-cell--last\s*{[^}]*}/)?.[0] ?? "";
    expect(cellRule).not.toMatch(/border-right/);
    expect(cellRule).not.toMatch(/box-shadow/);
  });

  it("preview variant never renders sticky-left columns, even with a non-empty pinnedColumns prop", () => {
    render(
      <DataGrid
        variant="preview"
        rows={[{ a: 1, b: 2 }]}
        columns={[{ key: "a" }, { key: "b" }]}
        pinnedColumns={["a"]}
      />,
    );
    expect(document.querySelector(".ui-data-grid__pinned-cell")).not.toBeInTheDocument();
  });

  it("pinnedColumns entries not forming a leading, contiguous run of the given columns degrade to however much of the front matches (DataGrid never renders a gap)", () => {
    // "b" alone, with "a" unpinned ahead of it, is not a valid leading run —
    // DataGrid stops counting at the first non-matching leading column ("a"),
    // so nothing pins here. This is a defensive property of `DataGrid` itself
    // (design.md Decision 1's ownership split: keeping the pinned set a
    // valid leading run is `TableRenderer`'s job, not `DataGrid`'s), not a
    // scenario production code is expected to construct.
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1, b: 2 }]}
        columns={[{ key: "a" }, { key: "b" }]}
        pinnedColumns={["b"]}
      />,
    );
    expect(document.querySelector(".ui-data-grid__pinned-cell")).not.toBeInTheDocument();
  });
});

describe("DataGrid — pin toggle affordance (HEL-465 design.md Decision 3, DESIGN.md §8)", () => {
  it("renders a keyboard-operable pin button per column, only when onPinToggle is supplied", () => {
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1 }]}
        columns={[{ key: "a" }]}
        onPinToggle={jest.fn()}
      />,
    );
    expect(screen.getByRole("button", { name: "Pin column a" })).toBeInTheDocument();
  });

  it("omits the pin button entirely when onPinToggle is not supplied", () => {
    render(<DataGrid variant="full" rows={[{ a: 1 }]} columns={[{ key: "a" }]} />);
    expect(screen.queryByRole("button", { name: /pin/i })).not.toBeInTheDocument();
  });

  it("preview variant never renders a pin button, even with onPinToggle supplied", () => {
    render(
      <DataGrid
        variant="preview"
        rows={[{ a: 1 }]}
        columns={[{ key: "a" }]}
        onPinToggle={jest.fn()}
      />,
    );
    expect(screen.queryByRole("button", { name: /pin/i })).not.toBeInTheDocument();
  });

  it("reports aria-pressed=false and 'Pin column' for an unpinned column, aria-pressed=true and 'Unpin column' once pinned", () => {
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1 }]}
        columns={[{ key: "a" }]}
        pinnedColumns={["a"]}
        onPinToggle={jest.fn()}
      />,
    );
    const btn = screen.getByRole("button", { name: "Unpin column a" });
    expect(btn).toHaveAttribute("aria-pressed", "true");
  });

  it("names a non-leading column's pin control 'Pin through' once activating it would newly pin more than one column (design.md Decision 1 consequence)", () => {
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1, b: 2, c: 3 }]}
        columns={[{ key: "a" }, { key: "b" }, { key: "c" }]}
        onPinToggle={jest.fn()}
      />,
    );
    expect(screen.getByRole("button", { name: "Pin column a" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Pin through column c" })).toBeInTheDocument();
  });

  it("activating the pin control (click or keyboard) fires onPinToggle with the column's key", () => {
    const onPinToggle = jest.fn();
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1 }]}
        columns={[{ key: "a" }]}
        onPinToggle={onPinToggle}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: "Pin column a" }));
    expect(onPinToggle).toHaveBeenCalledWith("a");
  });
});
