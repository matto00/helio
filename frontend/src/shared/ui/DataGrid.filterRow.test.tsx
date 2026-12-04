import { type ReactElement } from "react";
import { fireEvent, render, screen } from "@testing-library/react";
import { DataGrid, FRAME_FILTER_COLLAPSE_THRESHOLD_PX } from "./DataGrid";

// HEL-451: filter row rendering (task 3.1-3.2). Matching semantics live in
// `TableRenderer`'s `tableFilterPredicate.ts` — `DataGrid` only renders
// controls and reports raw changes.
describe("DataGrid — filter row (HEL-451)", () => {
  // HEL-451 design D4d: both filter rows sit behind ONE toggle, collapsed by
  // default when no filter is already active (seeded from `filters`).
  function expandFilters() {
    fireEvent.click(screen.getByRole("button", { name: "Filters" }));
  }

  it("renders no filter toggle when onFilterChange is omitted, even in the full variant", () => {
    const { container } = render(<DataGrid variant="full" rows={[{ a: 1, b: 2 }]} />);
    expect(container.querySelector(".ui-data-grid__filter-toolbar")).not.toBeInTheDocument();
    expect(container.querySelector(".ui-data-grid__filter-row")).not.toBeInTheDocument();
  });

  it("renders no filter toggle on the preview variant, even when onFilterChange is supplied", () => {
    const { container } = render(
      <DataGrid variant="preview" rows={[{ a: 1, b: 2 }]} onFilterChange={jest.fn()} />,
    );
    expect(container.querySelector(".ui-data-grid__filter-toolbar")).not.toBeInTheDocument();
  });

  it("the filter rows are collapsed by default (no active filter) and the toggle reveals them", () => {
    render(<DataGrid variant="full" rows={[{ a: 1, b: 2 }]} onFilterChange={jest.fn()} />);
    expect(
      screen.queryByRole("textbox", { name: "Quick filter across all columns" }),
    ).not.toBeInTheDocument();
    expandFilters();
    expect(
      screen.getByRole("textbox", { name: "Quick filter across all columns" }),
    ).toBeInTheDocument();
  });

  it("renders a quick-filter input and one per-column filter input, with accessible names, once expanded", () => {
    render(<DataGrid variant="full" rows={[{ a: 1, b: 2 }]} onFilterChange={jest.fn()} />);
    expandFilters();
    expect(
      screen.getByRole("textbox", { name: "Quick filter across all columns" }),
    ).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "Filter column a" })).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "Filter column b" })).toBeInTheDocument();
  });

  // HEL-1027 design.md D3 (task 4.5) — a column with `disabledReason` gets a disabled,
  // titled filter input, never indistinguishable from an active one.
  it("a column with disabledReason renders a disabled, titled filter input", () => {
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1, b: 2 }]}
        onFilterChange={jest.fn()}
        columns={[{ key: "a" }, { key: "b", disabledReason: "not eligible" }]}
      />,
    );
    expandFilters();
    const inputB = screen.getByRole("textbox", { name: "Filter column b" });
    expect(inputB).toBeDisabled();
    expect(inputB).toHaveAttribute("title", "not eligible");
    expect(screen.getByRole("textbox", { name: "Filter column a" })).not.toBeDisabled();
  });

  it("typing in the quick filter reports the FULL next filters value", () => {
    const onFilterChange = jest.fn();
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1, b: 2 }]}
        filters={{ columns: { a: "existing" } }}
        onFilterChange={onFilterChange}
      />,
    );
    // Already-active filter (`columns.a`) seeds the toggle expanded — no
    // click needed here.
    fireEvent.change(screen.getByRole("textbox", { name: "Quick filter across all columns" }), {
      target: { value: "term" },
    });
    expect(onFilterChange).toHaveBeenCalledWith({ quick: "term", columns: { a: "existing" } });
  });

  it("typing in a per-column filter reports the FULL next filters value, keyed by that column", () => {
    const onFilterChange = jest.fn();
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1, b: 2 }]}
        filters={{ quick: "existing" }}
        onFilterChange={onFilterChange}
      />,
    );
    fireEvent.change(screen.getByRole("textbox", { name: "Filter column b" }), {
      target: { value: "term" },
    });
    expect(onFilterChange).toHaveBeenCalledWith({ quick: "existing", columns: { b: "term" } });
  });
});

// HEL-451 design D4d/task 3c: the toggle row itself.
describe("DataGrid — filter toggle row (HEL-451 design D4d)", () => {
  it("renders the toggle ALWAYS when filterable, collapsed or not", () => {
    render(<DataGrid variant="full" rows={[{ a: 1 }]} onFilterChange={jest.fn()} />);
    expect(screen.getByRole("button", { name: "Filters" })).toBeInTheDocument();
  });

  it("with no filters active, the toggle carries no count and no Clear-all action", () => {
    render(<DataGrid variant="full" rows={[{ a: 1 }]} onFilterChange={jest.fn()} />);
    expect(screen.getByRole("button", { name: "Filters" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Clear all" })).not.toBeInTheDocument();
  });

  it("with an active filter, collapsed, the toggle shows the active count and Clear-all is reachable without expanding (task 3c.3)", () => {
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1 }]}
        filters={{ quick: "x" }}
        onFilterChange={jest.fn()}
      />,
    );
    // Collapse it back explicitly, to isolate "collapsed" from the
    // already-active-on-mount auto-expand seeding.
    fireEvent.click(screen.getByRole("button", { name: /Filters/ }));
    expect(
      screen.queryByRole("textbox", { name: "Quick filter across all columns" }),
    ).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Filters (1)" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Clear all" })).toBeInTheDocument();
  });

  it("counts the quick filter as one, and ANDs with active per-column terms", () => {
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1, b: 2 }]}
        filters={{ quick: "x", columns: { a: "y", b: "" } }}
        onFilterChange={jest.fn()}
      />,
    );
    // quick (1) + column a (1); column b is empty and does not count.
    expect(screen.getByRole("button", { name: "Filters (2)" })).toBeInTheDocument();
  });

  it("the active toggle is visually distinct (a dedicated modifier class), not merely a different label", () => {
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1 }]}
        filters={{ quick: "x" }}
        onFilterChange={jest.fn()}
      />,
    );
    expect(screen.getByRole("button", { name: "Filters (1)" })).toHaveClass(
      "ui-data-grid__filter-toggle-btn--active",
    );
  });

  it("Clear all fires onFilterChange with an empty filters value, reachable while collapsed", () => {
    const onFilterChange = jest.fn();
    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1 }]}
        filters={{ quick: "x" }}
        onFilterChange={onFilterChange}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: /Filters/ })); // collapse
    fireEvent.click(screen.getByRole("button", { name: "Clear all" }));
    expect(onFilterChange).toHaveBeenCalledWith({});
  });
});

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

  it("collapses the filter chrome by default when the frame is measured BELOW the threshold, even with a persisted filter already active", () => {
    const props = {
      variant: "full" as const,
      rows: [{ a: 1 }],
      filters: { quick: "x" }, // already active -> would otherwise seed expanded
      onFilterChange: jest.fn(),
    };
    const { container, rerender } = render(<DataGrid {...props} />);
    const frame = container.querySelector(".ui-data-grid__frame") as HTMLElement;
    stubFrameHeight(frame, FRAME_FILTER_COLLAPSE_THRESHOLD_PX - 1); // threshold - 1
    retriggerMeasurement(rerender, props);

    expect(
      screen.queryByRole("textbox", { name: "Quick filter across all columns" }),
    ).not.toBeInTheDocument();
    // Invariant 6 (D10-10): collapsed must not hide an active filter.
    expect(screen.getByRole("button", { name: "Filters (1)" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Clear all" })).toBeInTheDocument();
  });

  it("allows the filter chrome to expand by default when the frame is measured AT/ABOVE the threshold", () => {
    const props = {
      variant: "full" as const,
      rows: [{ a: 1 }],
      filters: { quick: "x" },
      onFilterChange: jest.fn(),
    };
    const { container, rerender } = render(<DataGrid {...props} />);
    const frame = container.querySelector(".ui-data-grid__frame") as HTMLElement;
    stubFrameHeight(frame, FRAME_FILTER_COLLAPSE_THRESHOLD_PX + 1); // threshold + 1
    retriggerMeasurement(rerender, props);

    expect(
      screen.getByRole("textbox", { name: "Quick filter across all columns" }),
    ).toBeInTheDocument();
  });

  it("REGRESSION GUARD (mutation-failable): a tall-enough frame with NO active filter is never force-EXPANDED (the override only ever COLLAPSES, it never fabricates an expand)", () => {
    const props = {
      variant: "full" as const,
      rows: [{ a: 1 }],
      onFilterChange: jest.fn(), // no `filters` -> filtering is false
    };
    const { container, rerender } = render(<DataGrid {...props} />);
    const frame = container.querySelector(".ui-data-grid__frame") as HTMLElement;
    stubFrameHeight(frame, 500); // well above threshold
    retriggerMeasurement(rerender, props);

    // Still collapsed -- nothing to expand into, since no filter is
    // active. The mutation this guards against: the height check alone
    // driving expansion regardless of `filtering`.
    expect(
      screen.queryByRole("textbox", { name: "Quick filter across all columns" }),
    ).not.toBeInTheDocument();
  });

  it("a user's explicit toggle click overrides the height-based default from then on ('collapse is a default, not a lock')", () => {
    const props = {
      variant: "full" as const,
      rows: [{ a: 1 }],
      filters: { quick: "x" },
      onFilterChange: jest.fn(),
    };
    const { container, rerender } = render(<DataGrid {...props} />);
    const frame = container.querySelector(".ui-data-grid__frame") as HTMLElement;
    stubFrameHeight(frame, 100); // well below threshold -> auto-collapsed
    retriggerMeasurement(rerender, props);
    expect(
      screen.queryByRole("textbox", { name: "Quick filter across all columns" }),
    ).not.toBeInTheDocument();

    // The user explicitly expands despite the short panel.
    fireEvent.click(screen.getByRole("button", { name: /Filters/ }));
    expect(
      screen.getByRole("textbox", { name: "Quick filter across all columns" }),
    ).toBeInTheDocument();

    // A subsequent re-measurement (e.g. another resize event) must NOT
    // re-collapse it -- the user's choice wins from here on.
    retriggerMeasurement(rerender, props);
    expect(
      screen.getByRole("textbox", { name: "Quick filter across all columns" }),
    ).toBeInTheDocument();
  });
});
