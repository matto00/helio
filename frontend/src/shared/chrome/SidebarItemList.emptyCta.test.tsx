import { render, screen, fireEvent, within } from "@testing-library/react";
import { SidebarItemList } from "./SidebarItemList";
import { items } from "../test/SidebarItemListFixtures";

// HEL-548 D4a/task 5.2 — `emptyCta` is consumed ONLY by the no-data branch;
// falls back to `onAdd` when unset (the four pre-existing call sites'
// shape, unaffected).
describe("SidebarItemList emptyCta (HEL-548 D4a)", () => {
  it("renders emptyCta (not onAdd) on the no-data empty state when both are technically available", () => {
    const onAdd = jest.fn();
    const emptyCtaClick = jest.fn();
    render(
      <SidebarItemList
        heading="Data Types"
        items={[]}
        initialLoad={false}
        onSelect={jest.fn()}
        emptyIcon={<span data-testid="stub-icon" />}
        emptyText="No types defined"
        onAdd={onAdd}
        emptyCta={{ label: "New pipeline", onClick: emptyCtaClick }}
      />,
    );

    fireEvent.click(screen.getByRole("button", { name: "New pipeline" }));
    expect(emptyCtaClick).toHaveBeenCalledTimes(1);
    expect(onAdd).not.toHaveBeenCalled();
  });

  it("falls back to onAdd's derived label when emptyCta is not provided (pre-existing four call sites, unaffected)", () => {
    const onAdd = jest.fn();
    render(
      <SidebarItemList
        heading="Data Sources"
        items={[]}
        initialLoad={false}
        onSelect={jest.fn()}
        emptyIcon={<span data-testid="stub-icon" />}
        onAdd={onAdd}
        addLabel="Add source"
      />,
    );

    const emptyState = screen.getByLabelText("No data sources yet");
    fireEvent.click(within(emptyState).getByRole("button", { name: "Add source" }));
    expect(onAdd).toHaveBeenCalledTimes(1);
  });

  // Skeptic final-gate round 1 CR1 — the fallback CTA rendered without a
  // leading glyph while the explicit `emptyCta` path (Data Types) and
  // `DashboardList`'s own `EmptyState` both carry `icon: <Plus />`, so
  // `/pipelines` and `/sources` showed the same-labelled action glyphed on
  // the main surface and bare on the sidebar, simultaneously on one screen.
  // Locks in that the fallback descriptor now carries an icon too, so the
  // uniformity can't silently regress back to a bare button.
  it("renders a leading icon on the fallback CTA (onAdd path), matching the explicit emptyCta path", () => {
    const onAdd = jest.fn();
    render(
      <SidebarItemList
        heading="Data Sources"
        items={[]}
        initialLoad={false}
        onSelect={jest.fn()}
        emptyIcon={<span data-testid="stub-icon" />}
        onAdd={onAdd}
        addLabel="Add source"
      />,
    );

    const emptyState = screen.getByLabelText("No data sources yet");
    const button = within(emptyState).getByRole("button", { name: "Add source" });
    expect(button.querySelector("svg")).toBeInTheDocument();
  });
});

// HEL-664 design.md D3 (design-gate round 1 fix): `renderRowAction` renders a
// genuine sibling of the row's own selectable button, not nested inside it —
// so a clickable control there needs no `stopPropagation()` to keep its own
// click from also firing `onSelect`.
describe("SidebarItemList renderRowAction", () => {
  it("renders the row action as a sibling of the row's own button", () => {
    render(
      <SidebarItemList
        heading="Chat"
        items={items}
        initialLoad={false}
        onSelect={jest.fn()}
        renderRowAction={(item) => <button type="button">{`Pin ${item.name}`}</button>}
      />,
    );

    const row = screen.getByText("Profit").closest("li");
    expect(row?.querySelector(".dashboard-list__row-action")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Pin Profit" })).toBeInTheDocument();
  });

  it("clicking the row action does not also dispatch onSelect", () => {
    const onSelect = jest.fn();
    render(
      <SidebarItemList
        heading="Chat"
        items={items}
        initialLoad={false}
        onSelect={onSelect}
        renderRowAction={(item) => <button type="button">{`Pin ${item.name}`}</button>}
      />,
    );

    fireEvent.click(screen.getByRole("button", { name: "Pin Profit" }));

    expect(onSelect).not.toHaveBeenCalled();
  });

  it("omits the row-action slot entirely when the prop is unset (other-sections guard)", () => {
    render(
      <SidebarItemList
        heading="Data Sources"
        items={items}
        initialLoad={false}
        onSelect={jest.fn()}
      />,
    );

    expect(document.querySelector(".dashboard-list__row-action")).not.toBeInTheDocument();
  });
});

// HEL-539 (skeptic-final-1.md CR2) — a fetch failure must read as an error
// (icon + role="alert" + intent-error tint) here too, matching
// DashboardList.tsx's sibling Dashboards section — not the old bare muted
// `<p role="alert">` that carried no visual error signal at all.
describe("SidebarItemList — error state (HEL-539)", () => {
  it("renders a visible, icon-paired error via StatusMessage on fetch failure", () => {
    render(
      <SidebarItemList
        heading="Data Sources"
        items={[]}
        initialLoad={false}
        error="Failed to load sources."
        onSelect={jest.fn()}
      />,
    );

    const alert = screen.getByRole("alert");
    expect(alert).toHaveTextContent("Failed to load sources.");
    expect(alert).toHaveClass("status-message--error");
    expect(alert.querySelector("svg")).toBeInTheDocument();
    // Deliberately no Retry — this component has no re-dispatchable fetch
    // wired through it.
    expect(screen.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
  });
});

// HEL-528 — initial-load skeleton, gated on the call site's own `initialLoad`
// flag rather than an internal `status === "loading"` check (design.md D11).
describe("SidebarItemList — loading state (HEL-528)", () => {
  it("renders shape-matched skeleton rows instead of a bare loading text line", () => {
    const { container } = render(
      <SidebarItemList heading="Data Sources" items={[]} initialLoad onSelect={jest.fn()} />,
    );

    expect(screen.queryByText(/loading/i)).not.toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(container.querySelectorAll(".ui-skeleton").length).toBeGreaterThan(0);
    expect(
      container.querySelector('.dashboard-list__items[aria-label="Loading data sources…"]'),
    ).toBeInTheDocument();
  });

  it("keeps rendering existing items during a refetch instead of flashing a skeleton (D4)", () => {
    const { container } = render(
      <SidebarItemList
        heading="Data Sources"
        items={items}
        initialLoad={false}
        onSelect={jest.fn()}
      />,
    );

    expect(container.querySelectorAll(".ui-skeleton").length).toBe(0);
    expect(screen.getByText("Profit")).toBeInTheDocument();
  });

  it("renders taller stacked-shape skeleton rows when rowShape is stacked (D9)", () => {
    const { container } = render(
      <SidebarItemList
        heading="Type Registry"
        items={[]}
        initialLoad
        rowShape="stacked"
        onSelect={jest.fn()}
      />,
    );

    const row = container.querySelector(".dashboard-list__button--stacked");
    expect(row).toBeInTheDocument();
    // Two skeleton lines (name + subtitle) inside the stacked row.
    expect(row?.querySelectorAll(".ui-skeleton").length).toBe(2);
  });

  it("renders single-line flat-shape skeleton rows by default", () => {
    const { container } = render(
      <SidebarItemList heading="Data Sources" items={[]} initialLoad onSelect={jest.fn()} />,
    );

    expect(container.querySelector(".dashboard-list__button--stacked")).not.toBeInTheDocument();
    const row = container.querySelector(".dashboard-list__button");
    expect(row?.querySelectorAll(".ui-skeleton").length).toBe(1);
  });
});
