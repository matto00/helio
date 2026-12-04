import { join } from "path";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { readCssWithImports } from "../../test/readCssWithImports";
import { DataGrid } from "./DataGrid";

describe("DataGrid — pin toggle affordance (HEL-465 design.md Decision 3, DESIGN.md §8)", () => {
  // HEL-465 skeptic-final-3 (BLOCKING, last round) — STATIC SOURCE: the
  // control used to be plain inline flow content in the header `<th>`,
  // which `white-space: nowrap; overflow: hidden; text-overflow: ellipsis`
  // (required for `table-layout: fixed`) laid out PAST the cell's own right
  // edge and clipped away entirely on any column whose header text actually
  // truncates — reproduced live on a real 82-column table (23/61 header
  // cells, 38%, had the button's box outside the cell; `elementFromPoint`
  // at its center hit a NEIGHBORING cell). Fixed by reusing
  // `.ui-data-grid__resize-handle`'s own `position: absolute` escape from
  // inline flow (HEL-253, same file) rather than inventing a new approach.
  // This test can ONLY assert the CSS declaration's SHAPE (jsdom has no
  // real text-metrics/ellipsis engine and no functioning
  // `elementFromPoint`, so it cannot reproduce "does this column's header
  // actually truncate" or "is the button's box inside the cell" at all) —
  // it is NOT proof the control stays clickable/focusable on a real
  // truncating column; the skeptic's own live `elementFromPoint`
  // reproduction against the running app, on a column that genuinely
  // truncates, is the only real evidence for that (see skeptic-final-3.md
  // and design.md Decision 3's own doc comment for the full statement of
  // this limitation, matching how the separator fix's own static-source
  // guard is scoped above).
  it("STATIC SOURCE: the pin toggle escapes inline flow via position: absolute (skeptic-final-3, not inline content that a truncating header could push out of the cell)", () => {
    const css = readCssWithImports(join(__dirname, "DataGrid.css"));
    const pinToggleRule =
      css.match(/\.ui-data-grid__table thead th \.ui-data-grid__pin-toggle-btn\s*{[^}]*}/)?.[0] ??
      "";
    expect(pinToggleRule).not.toBe("");
    expect(pinToggleRule).toMatch(/position:\s*absolute/);
    // A non-zero `right` offset, like the resize handle's own `right: 0`,
    // is what makes the position independent of the header label's actual
    // (possibly truncated) rendered width — this is the property that
    // fails if the rule regresses back to inline flow (no `position`/
    // `right` at all).
    expect(pinToggleRule).toMatch(/right:\s*var\(--space-6\)/);
  });

  // HEL-465 skeptic-final-4 CR1 (BLOCKING, last round) — STATIC SOURCE:
  // absolute positioning alone (the round-4 fix above) reserves no SPACE
  // for the pin toggle, so a truncating column's header label kept
  // rendering full-width and painting UNDERNEATH the icon (measured live:
  // 28/75 header cells once several columns are pinned — the feature's own
  // normal state, not a corner case). This test can only assert the
  // `<th>`'s reserved `padding-right` EXISTS and is applied to the correct
  // element — it is NOT proof the label actually ellipsizes/clips before
  // the icon on a real truncating column in the running app; jsdom has no
  // text-metrics engine to compute that. The skeptic's own live pixel
  // measurement (8/73 bare, 28/75 pinned, both themes) is the only real
  // evidence for that, matching the limitation already stated on the
  // sibling tests above.
  it("STATIC SOURCE: the header <th> reserves padding-right for the pin toggle, applied only when the toggle actually renders (skeptic-final-4 CR1)", () => {
    const css = readCssWithImports(join(__dirname, "DataGrid.css"));
    const reserveRule =
      css.match(
        /\.ui-data-grid--normal \.ui-data-grid__table thead th\.ui-data-grid__th--pin-reserve\s*{[^}]*}/,
      )?.[0] ?? "";
    expect(reserveRule).not.toBe("");
    expect(reserveRule).toMatch(/padding-right:\s*calc\(var\(--space-3\) \+ var\(--space-9\)\)/);

    render(
      <DataGrid
        variant="full"
        rows={[{ a: 1 }]}
        columns={[{ key: "a" }]}
        onPinToggle={jest.fn()}
      />,
    );
    const headerCell = screen.getByRole("columnheader");
    expect(headerCell).toHaveClass("ui-data-grid__th--pin-reserve");
  });

  it("STATIC SOURCE: a DataGrid with no onPinToggle never reserves header padding it doesn't need (skeptic-final-4 CR1 scoping)", () => {
    render(<DataGrid variant="full" rows={[{ a: 1 }]} columns={[{ key: "a" }]} />);
    const headerCell = screen.getByRole("columnheader");
    expect(headerCell).not.toHaveClass("ui-data-grid__th--pin-reserve");
  });

  // HEL-465 skeptic-final-4 CR2 (BLOCKING, last round) — STATIC SOURCE: on
  // a ≤430px/coarse-pointer surface, the pre-existing 44px touch-target
  // floor on the pin toggle collides with `position: absolute` inside a
  // ~35px-tall, `overflow: hidden` header row, clipping the (widened)
  // control 5-9px top/bottom and splitting its focus ring into two
  // disconnected bars (skeptic-final-4, probe-confirmed: reverting to
  // `position: static` grows the row to 61px in-browser and the clipping
  // disappears). This test can only assert the header row's own
  // `min-height` floor exists in the SAME media query as the 44px control
  // floor — it is NOT proof the control renders unclipped at a real
  // ≤430px/coarse-pointer viewport; jsdom has no viewport/pointer-media
  // emulation or real layout engine. The skeptic's own live measurement at
  // that specific surface is the only real evidence for that.
  it("STATIC SOURCE: the coarse-pointer/≤430px media query grows the header row to fit its own 44px control floor (skeptic-final-4 CR2)", () => {
    const css = readCssWithImports(join(__dirname, "DataGrid.css"));
    const coarsePointerBlock =
      css.match(/@media \(max-width: 430px\), \(pointer: coarse\) {[\s\S]*?\n}/)?.[0] ?? "";
    expect(coarsePointerBlock).not.toBe("");
    // Both the control's own 44px floor AND the header row's min-height
    // floor must live in the SAME media query — a row-height fix gated on
    // a different breakpoint than the control it's sized for would be
    // exactly the kind of drift this guard exists to catch.
    expect(coarsePointerBlock).toMatch(/\.ui-data-grid__pin-toggle-btn\s*{\s*min-height:\s*44px/);
    // HEL-1065 (design.md D4): `min-height: 48px` was a no-op on
    // `display: table-cell` and never actually grew the row — changed to
    // `height`. Value corrected 48px -> 54px post-escalation (design.md
    // D3 correction): 48px left the focus ring clipped by ~2.25px per
    // edge, and even 52px (the naive 44 + 2*(outline-width+outline-offset)
    // arithmetic) left a ~0.25px top-edge overflow, live-measured. This
    // regex only guards the value/co-location; see
    // e2e/hel1065-pin-toggle-css-fixes.spec.ts for the rendered-effect
    // (unclipped control + focus ring) assertion this test cannot make.
    expect(coarsePointerBlock).toMatch(/\.ui-data-grid__table thead th\s*{\s*height:\s*54px/);
  });
});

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

  function renderAt(density: "condensed" | "normal" | "spacious", scrollTop: number) {
    stubRowHeight(ROW_HEIGHT);
    const rows = makeRows(ROW_COUNT);
    const { container } = render(
      <DataGrid
        variant="full"
        rows={rows}
        columns={[{ key: "id" }, { key: "value" }]}
        density={density}
      />,
    );
    const scroller = container.querySelector(".ui-data-grid") as HTMLElement;
    stubScrollContainer(scroller, VIEWPORT_HEIGHT, scrollTop);
    fireEvent.scroll(scroller);
    return { container, scroller };
  }

  it.each(["condensed", "normal", "spacious"] as const)(
    "mounts a bounded slice of %s-density rows out of several thousand, not the whole row set",
    (density) => {
      const { container } = renderAt(density, 0);
      const mountedDataRows = container.querySelectorAll("tbody tr:not([aria-hidden])");
      expect(mountedDataRows.length).toBeGreaterThan(0);
      // The failable form of AC1's "stable, bounded DOM node count" — well
      // below the 5,000-row total, at any density.
      expect(mountedDataRows.length).toBeLessThan(200);
    },
  );

  it("REGRESSION GUARD (mutation-failable): scrolling deep into a several-thousand-row table still mounts a bounded slice, not the top of the list", () => {
    const { container } = renderAt("normal", ROW_HEIGHT * 2500);
    const mountedDataRows = container.querySelectorAll("tbody tr:not([aria-hidden])");
    expect(mountedDataRows.length).toBeGreaterThan(0);
    expect(mountedDataRows.length).toBeLessThan(200);
    // The scrolled-to rows must be from the middle of the set, not row 0 —
    // guards against a windowing bug that always renders the same slice
    // regardless of scroll position.
    const firstVisibleCell = mountedDataRows[0].querySelector("td");
    expect(firstVisibleCell?.textContent).not.toBe("row-0");
  });

  it("renders a top spacer row sized to the skipped rows' total height, hidden from the accessibility tree", () => {
    const { container } = renderAt("normal", ROW_HEIGHT * 2500);
    const topSpacer = container.querySelector('tbody tr[aria-hidden="true"]') as HTMLElement;
    expect(topSpacer).toBeTruthy();
    const spacerCell = topSpacer.querySelector("td") as HTMLElement;
    expect(spacerCell).toHaveClass("ui-data-grid__row-spacer-cell");
    // The spacer's height must be a positive multiple of the row height —
    // the failable form of "scrollHeight matches rowCount * rowHeight".
    const spacerHeightPx = parseFloat(spacerCell.style.height);
    expect(spacerHeightPx).toBeGreaterThan(0);
    expect(spacerHeightPx % ROW_HEIGHT).toBe(0);
  });

  it("exposes aria-rowcount (header-inclusive) and true, window-independent aria-rowindex per mounted row", () => {
    const { container } = renderAt("normal", ROW_HEIGHT * 2500);
    const table = container.querySelector("table") as HTMLElement;
    expect(table).toHaveAttribute("aria-rowcount", String(ROW_COUNT + 1));

    const mountedDataRows = Array.from(
      container.querySelectorAll("tbody tr:not([aria-hidden])"),
    ) as HTMLElement[];
    const firstRowIndex = Number(mountedDataRows[0].getAttribute("aria-rowindex"));
    // Window-independent: scrolled deep into the list, the first MOUNTED
    // row's true position is nowhere near 2 (the un-scrolled first data
    // row's aria-rowindex) — the bug this guards against is reporting
    // position WITHIN the mounted window instead of true position.
    expect(firstRowIndex).toBeGreaterThan(100);
    // Every mounted row's index increases by exactly 1 from the previous.
    for (let i = 1; i < mountedDataRows.length; i++) {
      const prev = Number(mountedDataRows[i - 1].getAttribute("aria-rowindex"));
      const curr = Number(mountedDataRows[i].getAttribute("aria-rowindex"));
      expect(curr).toBe(prev + 1);
    }
  });

  it("REGRESSION GUARD (mutation-failable): spacer rows are excluded from the accessibility tree", () => {
    const { container } = renderAt("normal", ROW_HEIGHT * 2500);
    const spacers = container.querySelectorAll('tbody tr[aria-hidden="true"]');
    expect(spacers.length).toBeGreaterThan(0);
    for (const spacer of Array.from(spacers)) {
      expect(spacer).not.toHaveAttribute("aria-rowindex");
    }
  });

  it("the true last data row loses its border only when a nonzero trailing spacer displaces it from :last-child", () => {
    // Scrolled to the very bottom of the list -> no trailing spacer (D6).
    const { container: atBottom } = renderAt("normal", ROW_HEIGHT * (ROW_COUNT - 5));
    expect(atBottom.querySelector(".ui-data-grid__row--no-border")).toBeNull();

    // Scrolled to the middle -> a nonzero trailing spacer is present, so the
    // true last MOUNTED row must carry the explicit no-border class.
    const { container: inMiddle } = renderAt("normal", ROW_HEIGHT * 2500);
    const spacers = inMiddle.querySelectorAll('tbody tr[aria-hidden="true"]');
    expect(spacers.length).toBe(2); // top AND bottom spacer both present
    expect(inMiddle.querySelector(".ui-data-grid__row--no-border")).not.toBeNull();
  });

  // HEL-458 evaluation-1.md Change Request #1 (BLOCKING) — probe-confirmed
  // live repro: growing a panel's height via its resize handle WITHOUT an
  // intervening scroll left the mounted window sized for the old, smaller
  // viewport (a visible blank strip below the last mounted row). Mirrors
  // `ChartPanel.test.tsx`'s `FakeResizeObserver` pattern — jsdom has no
  // real `ResizeObserver`, so the container's resize path can only be
  // exercised by installing a fake one and firing its callback manually.
  describe("re-measures on container resize, not only mount and scroll (evaluation-1.md CR1)", () => {
    type ObserverCallback = () => void;
    let observerCallback: ObserverCallback | null = null;
    const originalResizeObserver = (global as { ResizeObserver?: unknown }).ResizeObserver;

    beforeEach(() => {
      observerCallback = null;
      class FakeResizeObserver {
        constructor(cb: ObserverCallback) {
          observerCallback = cb;
        }
        observe() {
          /* no-op: the test triggers `observerCallback` manually */
        }
        disconnect() {}
      }
      (global as { ResizeObserver?: unknown }).ResizeObserver = FakeResizeObserver;
    });

    afterEach(() => {
      (global as { ResizeObserver?: unknown }).ResizeObserver = originalResizeObserver;
    });

    it("REGRESSION GUARD (mutation-failable): mounted row count grows to cover a container that grew without a scroll event", () => {
      stubRowHeight(ROW_HEIGHT);
      const rows = makeRows(ROW_COUNT);
      const { container } = render(
        <DataGrid variant="full" rows={rows} columns={[{ key: "id" }, { key: "value" }]} />,
      );
      const scroller = container.querySelector(".ui-data-grid") as HTMLElement;

      // Small viewport at mount, no scroll — matches the live repro's
      // starting `clientHeight` (~121px).
      stubScrollContainer(scroller, 120, 0);
      const mountedBefore = container.querySelectorAll("tbody tr:not([aria-hidden])").length;

      // The container grows substantially (the live repro's ~1451px) with
      // NO scroll event in between — only the ResizeObserver fires, exactly
      // like a dashboard panel resize handle.
      stubScrollContainer(scroller, 1450, 0);
      act(() => {
        observerCallback?.();
      });

      const mountedAfter = container.querySelectorAll("tbody tr:not([aria-hidden])").length;
      expect(mountedAfter).toBeGreaterThan(mountedBefore);
      // The failable form of "no blank strip": enough rows are mounted to
      // cover the new viewport height, not just marginally more than before.
      expect(mountedAfter).toBeGreaterThanOrEqual(Math.ceil(1450 / ROW_HEIGHT));
    });
  });
});
