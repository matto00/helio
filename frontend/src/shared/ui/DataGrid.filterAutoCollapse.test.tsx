import { join } from "path";
import { type ReactElement } from "react";
import { fireEvent, render, screen } from "@testing-library/react";
import { readCssWithImports } from "../../test/readCssWithImports";
import {
  DataGrid,
  FRAME_FILTER_COLLAPSE_THRESHOLD_PX,
  GRID_MIN_USABLE_HEIGHT_PX,
} from "./DataGrid";

// HEL-451 design D10-11 (owner-ruled): auto-collapse below a measured
// height threshold, so a persisted filter cannot force-expand chrome the
// enforced minimum panel size cannot hold (evaluation-2's blocking
// finding). jsdom's `clientHeight` is always 0 unless a test stubs it, so
// the height-based override is inert by default (see DataGrid.tsx's
// comment on why 0 means "unmeasured", not "collapse") — these tests stub
// the frame's `clientHeight` explicitly and RE-RENDER to retrigger the
// measuring `useLayoutEffect`, mirroring this file's existing
// `stubColumnWidth`/sticky-offset stubbing pattern.
describe("DataGrid — height-based filter auto-collapse (HEL-451 design D10-11)", () => {
  function stubFrameHeight(root: HTMLElement, height: number) {
    Object.defineProperty(root, "clientHeight", { configurable: true, value: height });
  }

  /**
   * The measuring `useLayoutEffect`'s dep array is `[filterable,
   * applyHeightBasedDefault]`, and `applyHeightBasedDefault` only changes
   * identity when `filtering` changes -- so a prop change that leaves both
   * unchanged (e.g. `density`) does NOT retrigger it, matching real usage
   * (the effect re-runs on a real ancestor resize via the `ResizeObserver`
   * effect, which jsdom does not implement). To retrigger the effect
   * WITHOUT changing `filtering` (so the "already active filter" scenario
   * stays realistic throughout), this toggles `onFilterChange`
   * undefined-then-defined, flipping `filterable` off and back on -- the
   * SAME dependency the real `ResizeObserver` effect also gates on.
   */
  function retriggerMeasurement(
    rerender: (el: ReactElement) => void,
    props: Parameters<typeof DataGrid>[0],
  ) {
    rerender(<DataGrid {...props} onFilterChange={undefined} />);
    rerender(<DataGrid {...props} />);
  }

  // HEL-451 design D10-11, CORRECTED (skeptic-evaluator cycle 3 CR1,
  // BLOCKING) — the message must render UNCONDITIONALLY. An earlier
  // revision gated it on `filterExpanded` too, which suppressed the
  // explanation entirely at exactly the short-panel heights where
  // auto-collapse forces the default -- "a filter matching nothing
  // renders as a confident wrong answer," the defect this ticket exists
  // to fix. This is the required mutation-failable guard: it must be
  // present in BOTH expansion states.
  it("REGRESSION GUARD: with a filter active and zero matches, an explanation is present in BOTH the collapsed and expanded states (D10-11 must never suppress it)", () => {
    const props = {
      variant: "full" as const,
      rows: [] as Record<string, unknown>[],
      columns: [{ key: "a" }],
      filters: { quick: "nothing matches" },
      onFilterChange: jest.fn(),
      emptyText: "No rows match your filter.",
    };

    // Collapsed (below threshold).
    const { container, rerender } = render(<DataGrid {...props} />);
    const frame = container.querySelector(".ui-data-grid__frame") as HTMLElement;
    stubFrameHeight(frame, 100);
    retriggerMeasurement(rerender, props);

    let filteredEmpty = container.querySelector(".ui-data-grid__filtered-empty");
    expect(filteredEmpty).not.toBeNull();
    expect(filteredEmpty).toHaveTextContent("No rows match your filter.");
    expect(filteredEmpty).toHaveClass("ui-data-grid__filtered-empty--compact");
    // The escape hatch (invariant 6) is still reachable via the toolbar too.
    expect(screen.getByRole("button", { name: "Filters (1)" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Clear all" })).toBeInTheDocument();

    // Expanded (above threshold): explanation still present, now full-form.
    stubFrameHeight(frame, 500);
    retriggerMeasurement(rerender, props);
    filteredEmpty = container.querySelector(".ui-data-grid__filtered-empty");
    expect(filteredEmpty).not.toBeNull();
    expect(filteredEmpty).toHaveTextContent("No rows match your filter.");
    expect(filteredEmpty).not.toHaveClass("ui-data-grid__filtered-empty--compact");
  });

  it("the compact presentation clamps the text but keeps it accessible via the title attribute", () => {
    const props = {
      variant: "full" as const,
      rows: [] as Record<string, unknown>[],
      columns: [{ key: "a" }],
      filters: { quick: "nothing matches" },
      onFilterChange: jest.fn(),
      emptyText: "No rows match your filter in the 200 rows loaded so far.",
    };
    const { container, rerender } = render(<DataGrid {...props} />);
    const frame = container.querySelector(".ui-data-grid__frame") as HTMLElement;
    stubFrameHeight(frame, 100);
    retriggerMeasurement(rerender, props);

    const message = container.querySelector(".ui-data-grid__filtered-empty .ui-data-grid__empty");
    expect(message).toHaveAttribute(
      "title",
      "No rows match your filter in the 200 rows loaded so far.",
    );
  });

  // HEL-451 design D10-12 (skeptic-evaluator cycle 4, BLOCKING) — the
  // cycle-3 threshold (151px) excluded the filtered-empty message on the
  // reasoning that it was "separately bounded", which is true only of its
  // COMPACT (44px) form. At/above the threshold the message reverts to
  // its FULL (86px, measured live) form, so the real chrome the app must
  // hold in the filtered-empty state at its own threshold was
  // `37 + 37 + 86 = 160px` -- MORE than 151px. This is the mutation-
  // failable form of that arithmetic: the exported constant must be large
  // enough to hold the full-message worst case plus a minimum usable
  // grid, not merely the chrome controls alone. Lowering the threshold
  // back toward the chrome-only floor (143-151px) must turn this red.
  it("REGRESSION GUARD (mutation-failable): the threshold holds the FULL (unclamped) filtered-empty message, not only the chrome controls", () => {
    const TOOLBAR_HEIGHT = 37;
    const QUICK_FILTER_ROW_HEIGHT = 37;
    const FULL_MESSAGE_HEIGHT = 86; // evaluation-3.md, measured live
    const honestExpandedFloor =
      TOOLBAR_HEIGHT + QUICK_FILTER_ROW_HEIGHT + FULL_MESSAGE_HEIGHT + GRID_MIN_USABLE_HEIGHT_PX;
    expect(FRAME_FILTER_COLLAPSE_THRESHOLD_PX).toBeGreaterThanOrEqual(honestExpandedFloor);
  });

  // HEL-451 design D10-12 — THE LOAD-BEARING GUARD for "the table shell
  // survives collapse [or a user override], not just the explanation"
  // (the invariant the evaluator named explicitly; `:861` covers the
  // message, this covers the GRID). This is the guard that actually
  // enforces the invariant: jsdom cannot compute enforced `min-height`
  // layout, so a DOM-presence check (see the NEXT test) cannot tell a
  // crushed grid from a usable one -- evaluation-3.md measured 61
  // per-column inputs present in the DOM inside a 7px crushed grid, so
  // "present in the DOM" was never the failing property, rendered height
  // was. Only a static assertion on the CSS RULE that enforces the pixel
  // floor is mutation-failable against the actual defect. Kept in sync
  // with the exported `GRID_MIN_USABLE_HEIGHT_PX` constant per its own
  // doc comment.
  it("STATIC SOURCE REGRESSION GUARD (THE invariant guard for grid-survives-collapse): .ui-data-grid--full carries a min-height floor matching GRID_MIN_USABLE_HEIGHT_PX", () => {
    const css = readCssWithImports(join(__dirname, "DataGrid.css"));
    const rule = css.match(/\.ui-data-grid--full\s*{[^}]*}/)?.[0] ?? "";
    expect(rule).toMatch(new RegExp(`min-height:\\s*${GRID_MIN_USABLE_HEIGHT_PX}px`));
  });

  // HEL-451 design D10-12 — CORRECTED (skeptic-evaluator cycle 5): this
  // test previously claimed to guard "the table shell survives collapse",
  // which OVERSTATED what it proves. The header row and per-column filter
  // inputs were ALREADY present in the DOM in the crushed-grid defect
  // state (evaluation-3.md: 61 inputs inside a 7px grid) -- so a
  // DOM-presence assertion would not have caught either crush. Kept, per
  // the evaluator's instruction, as a STRUCTURAL check with an honest
  // description: it documents that the shell's markup is unconditional
  // (never removed by the collapse/override logic), which is a real,
  // narrower property worth locking in on its own -- it is NOT a
  // substitute for the CSS floor guard above, which is the one that
  // actually protects the invariant jsdom cannot lay out for itself.
  it("STRUCTURAL CHECK (not a layout guard -- see the CSS floor guard above for the real invariant): the header row and per-column filter markup is never conditionally removed by the collapse/override logic", () => {
    const props = {
      variant: "full" as const,
      rows: [{ a: 1, b: 2 }],
      filters: { quick: "x" },
      onFilterChange: jest.fn(),
    };
    const { container, rerender } = render(<DataGrid {...props} />);
    const frame = container.querySelector(".ui-data-grid__frame") as HTMLElement;
    // Far below even the pre-D10-12 threshold -- a panel no expanded
    // chrome could ever fit, exactly the state the CSS floor (not the
    // threshold) must keep usable. This height alone proves nothing about
    // whether the grid is actually VISIBLE at this size (jsdom cannot
    // say) -- only that the markup itself is not stripped out.
    stubFrameHeight(frame, 80);
    retriggerMeasurement(rerender, props);

    // Collapsed by default at this height.
    expect(
      screen.queryByRole("textbox", { name: "Quick filter across all columns" }),
    ).not.toBeInTheDocument();

    // The user overrides it anyway (D10-11 sanctions this).
    fireEvent.click(screen.getByRole("button", { name: /Filters/ }));

    expect(container.querySelector(".ui-data-grid__header-row")).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "Filter column a" })).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "Filter column b" })).toBeInTheDocument();
  });
});

// HEL-451 design D5: the extended empty state (task 3.3/3.3a).
describe("DataGrid — extended empty state (HEL-451 design D5)", () => {
  it("with no emptyAction and no active filter, renders EXACTLY the pre-HEL-451 markup (bare <p>)", () => {
    // Named non-panel consumer (task 3.3): matches SourceDetailPanel's own
    // call shape (preview variant, custom emptyText, no filtering at all).
    const { container } = render(
      <DataGrid variant="preview" rows={[]} emptyText="Source returned no rows." />,
    );
    expect(container.innerHTML).toBe('<p class="ui-data-grid__empty">Source returned no rows.</p>');
  });

  it("with an emptyAction supplied and no filter active, renders the message plus the action beneath it", () => {
    render(
      <DataGrid
        variant="full"
        rows={[]}
        emptyText="Nothing here."
        emptyAction={<button type="button">Do something</button>}
      />,
    );
    expect(screen.getByText("Nothing here.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Do something" })).toBeInTheDocument();
  });

  it("a FILTERED empty result renders the full grid shell (region, table, thead+filter row), not a bare <p>", () => {
    const { container } = render(
      <DataGrid
        variant="full"
        rows={[]}
        columns={[{ key: "a" }]}
        filters={{ quick: "nothing matches" }}
        onFilterChange={jest.fn()}
        emptyText="No rows match your filter."
        emptyAction={<button type="button">Clear filters</button>}
      />,
    );
    expect(container.querySelector('[role="region"]')).toBeInTheDocument();
    expect(container.querySelector("table")).toBeInTheDocument();
    expect(container.querySelector(".ui-data-grid__filter-row")).toBeInTheDocument();
    expect(screen.getByText("No rows match your filter.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Clear filters" })).toBeInTheDocument();
  });

  // HEL-451 design D10-6/D10-8 — retargeted: the filtered-empty message no
  // longer renders as a `colSpan` row inside `tbody` (that mechanism is
  // exactly what D10 deletes). Instead the message renders as frame chrome
  // BEFORE the scroll container (D10-2), and `tbody` itself is genuinely
  // empty (no `<tr>` at all) rather than filled with one spanning row.
  it("D10-6/D10-8: the filtered-empty message renders as frame chrome, and tbody has zero rows", () => {
    const { container } = render(
      <DataGrid
        variant="full"
        rows={[]}
        columns={[{ key: "a" }, { key: "b" }]}
        filters={{ quick: "x" }}
        onFilterChange={jest.fn()}
        emptyText="No rows match your filter."
      />,
    );
    expect(container.querySelector("tbody td")).toBeNull();
    expect(container.querySelector("tbody")?.children).toHaveLength(0);
    const filteredEmpty = container.querySelector(".ui-data-grid__filtered-empty");
    expect(filteredEmpty).not.toBeNull();
    expect(filteredEmpty).toHaveTextContent("No rows match your filter.");
    // The shell (thead + per-column filter row) still renders (D10-8): the
    // input that produced the empty result stays visible and editable.
    expect(container.querySelector(".ui-data-grid__filter-row--columns")).toBeInTheDocument();
  });
});

// HEL-451 design D10-9 — retargeted. The mechanism these two describe
// blocks guarded (three sticky `<thead>` rows all colliding on `top: 0`,
// and a `colSpan` chrome cell's width unbounded against the scroll
// viewport) no longer exists after the D10 reframe: the toggle row and
// quick-filter row moved OUTSIDE the table as ordinary block-level chrome
// (D10-2), so there is nothing left inside `<thead>` to collide except the
// column-header row and the one remaining sticky row, the per-column
// filter row (which STAYS in the table, D10-2). `:840`'s property —
// "sticky offsets must be measured, not hardcoded to a colliding
// constant" — is real machinery D10 KEEPS (D10-7) and is retargeted below,
// not dropped.
describe("DataGrid — sticky filter-row offset (HEL-451 design D4e/D10-7)", () => {
  const HEADER_HEIGHT = 34;

  function stubHeaderRowHeight() {
    jest.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(function (
      this: HTMLElement,
    ) {
      const cls = this.className || "";
      const height = cls.includes("ui-data-grid__header-row") ? HEADER_HEIGHT : 20;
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
  }

  afterEach(() => jest.restoreAllMocks());

  it("resolves the per-column filter row's top to the MEASURED column-header row height, not a guessed constant", () => {
    stubHeaderRowHeight();
    const { container } = render(
      <DataGrid
        variant="full"
        rows={[{ a: 1 }]}
        filters={{ quick: "x" }} // already active -> seeded expanded
        onFilterChange={jest.fn()}
      />,
    );

    const columnsTh = container.querySelector(
      ".ui-data-grid__filter-row--columns th",
    ) as HTMLElement;
    expect(parseFloat(columnsTh.style.top)).toBe(HEADER_HEIGHT);
  });

  it("REGRESSION GUARD (mutation-failable): hardcoding the per-column filter row's top to 0 is exactly the collapse-onto-the-header defect this measurement guards against", () => {
    stubHeaderRowHeight();
    const { container } = render(
      <DataGrid
        variant="full"
        rows={[{ a: 1 }]}
        filters={{ quick: "x" }}
        onFilterChange={jest.fn()}
      />,
    );
    const columnsTh = container.querySelector(
      ".ui-data-grid__filter-row--columns th",
    ) as HTMLElement;
    // The bug this guards against: `top` resolving to "0px" (the header
    // row's own default) instead of the header row's measured height.
    expect(columnsTh.style.top).not.toBe("0px");
    expect(parseFloat(columnsTh.style.top)).toBe(HEADER_HEIGHT);
  });
});
