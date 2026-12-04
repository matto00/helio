import { render, screen, fireEvent, within } from "@testing-library/react";
import { SidebarItemList } from "./SidebarItemList";
import { items } from "../test/SidebarItemListFixtures";

function renderList(deleteWarning?: (item: { id: string; name: string }) => string | null) {
  return render(
    <SidebarItemList
      heading="Data Sources"
      items={items}
      initialLoad={false}
      onSelect={jest.fn()}
      onDelete={jest.fn()}
      deleteWarning={deleteWarning}
    />,
  );
}

function openDeleteConfirm(itemName: string) {
  fireEvent.click(screen.getByRole("button", { name: `${itemName} actions` }));
  fireEvent.click(screen.getByRole("menuitem", { name: "Delete" }));
}

// HEL-718 evaluation-1.md Change Request 1: the header "+" add button
// reused DashboardList.css's `.dashboard-list__add` class (imported at the
// top of this file) and was left unstyled when that recipe was deleted in
// favor of the shared IconButton primitive -- this locks in that the button
// is now a real IconButton instance (not just carrying an aria-label) so a
// future CSS-consolidation pass can't silently regress it the same way.
describe("SidebarItemList header add button (HEL-718)", () => {
  it("renders the add button as an IconButton with a matching title tooltip", () => {
    render(
      <SidebarItemList
        heading="Data Pipelines"
        items={items}
        initialLoad={false}
        onSelect={jest.fn()}
        onAdd={jest.fn()}
        addLabel="New pipeline"
      />,
    );

    const addButton = screen.getByRole("button", { name: "New pipeline" });
    expect(addButton).toHaveClass("ui-icon-btn", "ui-icon-btn--secondary", "ui-icon-btn--xs");
    expect(addButton).toHaveAttribute("title", "New pipeline");
  });

  it("calls onAdd when clicked", () => {
    const onAdd = jest.fn();
    render(
      <SidebarItemList
        heading="Data Pipelines"
        items={items}
        initialLoad={false}
        onSelect={jest.fn()}
        onAdd={onAdd}
        addLabel="New pipeline"
      />,
    );

    fireEvent.click(screen.getByRole("button", { name: "New pipeline" }));

    expect(onAdd).toHaveBeenCalledTimes(1);
  });

  it("defaults the aria-label from heading when addLabel is omitted", () => {
    render(
      <SidebarItemList
        heading="Data Sources"
        items={items}
        initialLoad={false}
        onSelect={jest.fn()}
        onAdd={jest.fn()}
      />,
    );

    expect(screen.getByRole("button", { name: "Add data source" })).toBeInTheDocument();
  });
});

describe("SidebarItemList filter-clear button (HEL-718)", () => {
  it("has a visible title tooltip matching its aria-label once a filter query is entered", () => {
    render(
      <SidebarItemList
        heading="Data Sources"
        items={items}
        initialLoad={false}
        onSelect={jest.fn()}
      />,
    );

    fireEvent.change(screen.getByLabelText("Filter data sources by name"), {
      target: { value: "prof" },
    });

    expect(screen.getByRole("button", { name: "Clear filter" })).toHaveAttribute(
      "title",
      "Clear filter",
    );
  });
});

describe("SidebarItemList delete-confirm warning", () => {
  it("shows the dependency warning while confirming when deleteWarning returns text", () => {
    renderList((item) =>
      item.id === "src-1" ? "2 pipelines read from this source and will stop working." : null,
    );

    openDeleteConfirm("Profit");

    expect(screen.getByRole("alert")).toHaveTextContent(
      "2 pipelines read from this source and will stop working.",
    );
    expect(screen.getByRole("button", { name: "Confirm delete Profit" })).toBeInTheDocument();
  });

  it("shows no warning when deleteWarning returns null", () => {
    renderList(() => null);

    openDeleteConfirm("Netflix");

    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Confirm delete Netflix" })).toBeInTheDocument();
  });

  it("shows no warning when deleteWarning is not provided", () => {
    renderList();

    openDeleteConfirm("Profit");

    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });
});

describe("SidebarItemList subtitle (provenance)", () => {
  it("renders the subtitle under the name when an item sets one", () => {
    render(
      <SidebarItemList
        heading="Type Registry"
        items={[{ id: "t-1", name: "RevenueRow", subtitle: "Pipeline: Revenue ETL" }]}
        initialLoad={false}
        onSelect={jest.fn()}
      />,
    );

    const row = screen.getByText("RevenueRow").closest("li");
    expect(row?.querySelector(".dashboard-list__subtitle")).toHaveTextContent(
      "Pipeline: Revenue ETL",
    );
  });

  it("renders no subtitle element for items that omit one (other-sections guard)", () => {
    render(
      <SidebarItemList
        heading="Type Registry"
        items={[{ id: "t-1", name: "RevenueRow" }]}
        initialLoad={false}
        onSelect={jest.fn()}
      />,
    );

    const row = screen.getByText("RevenueRow").closest("li");
    expect(row?.querySelector(".dashboard-list__subtitle")).not.toBeInTheDocument();
  });

  it("filters on name only — a subtitle-only match yields the no-matches state", () => {
    render(
      <SidebarItemList
        heading="Type Registry"
        items={[{ id: "t-1", name: "RevenueRow", subtitle: "Pipeline: Revenue ETL" }]}
        initialLoad={false}
        onSelect={jest.fn()}
      />,
    );

    fireEvent.change(screen.getByRole("textbox", { name: /Filter type registry by name/i }), {
      target: { value: "Revenue ETL" },
    });

    expect(screen.getByText("No matches")).toBeInTheDocument();
    expect(screen.queryByText("RevenueRow")).not.toBeInTheDocument();
  });
});

// HEL-548 D3/task 6.2/6.4 — filter-to-zero is its own EmptyState (SearchX
// icon, "No matches" title, query-quoting description, "Clear filter" CTA),
// distinct from the no-data-yet state and shared by every section that
// reuses this component.
describe("SidebarItemList filtered empty state (HEL-548 D3)", () => {
  it("names the query and offers a Clear filter action, distinct from the no-data empty state", () => {
    render(
      <SidebarItemList
        heading="Data Sources"
        items={items}
        initialLoad={false}
        onSelect={jest.fn()}
        emptyIcon={<span data-testid="stub-icon" />}
        emptyText="Connect a data source"
      />,
    );

    fireEvent.change(screen.getByLabelText("Filter data sources by name"), {
      target: { value: "zzz-nope" },
    });

    const filteredState = screen.getByLabelText("No matches");
    expect(
      within(filteredState).getByText('No data sources match "zzz-nope".'),
    ).toBeInTheDocument();
    // Distinct from the no-data title — never rendered here.
    expect(screen.queryByText("Connect a data source")).not.toBeInTheDocument();
    expect(within(filteredState).getByRole("button", { name: "Clear filter" })).toBeInTheDocument();
  });

  it("clearing the filtered empty state's CTA restores the list", () => {
    render(
      <SidebarItemList
        heading="Data Sources"
        items={items}
        initialLoad={false}
        onSelect={jest.fn()}
      />,
    );

    fireEvent.change(screen.getByLabelText("Filter data sources by name"), {
      target: { value: "zzz-nope" },
    });
    fireEvent.click(
      within(screen.getByLabelText("No matches")).getByRole("button", { name: "Clear filter" }),
    );

    expect(screen.getByText("Profit")).toBeInTheDocument();
    expect(screen.getByText("Netflix")).toBeInTheDocument();
  });
});
