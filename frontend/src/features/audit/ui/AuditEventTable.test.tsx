import { fireEvent, render, screen } from "@testing-library/react";

import { AuditEventTable } from "./AuditEventTable";
import type { AuditEvent } from "../types/auditEvent";
import type { AuditSort } from "../types/auditSort";

function event(overrides: Partial<AuditEvent>): AuditEvent {
  return {
    id: "e-1",
    actorUserId: "u-1",
    actorTokenId: null,
    source: "ui",
    action: "dashboard.create",
    resourceType: "dashboard",
    resourceId: "d-1",
    metadata: null,
    createdAt: "2026-01-01T00:00:00Z",
    ...overrides,
  };
}

function rowOrder() {
  return screen
    .getAllByRole("row")
    .slice(1)
    .map((row) => row.textContent);
}

const NEWEST: AuditSort = { key: "createdAt", direction: "desc" };

// HEL-2047: the table is controlled. The server sorts; the table shows rows in the order it is given.
describe("AuditEventTable (controlled, server-sorted)", () => {
  const first = event({ id: "e-first", action: "zzz.create", createdAt: "2026-01-01T00:00:00Z" });
  const second = event({ id: "e-second", action: "aaa.create", createdAt: "2026-06-01T00:00:00Z" });

  it("renders rows in exactly the order given, with no client-side re-sort", () => {
    render(<AuditEventTable events={[first, second]} sortState={NEWEST} onSort={jest.fn()} />);
    expect(rowOrder()[0]).toContain("zzz.create");
    expect(rowOrder()[1]).toContain("aaa.create");
  });

  it("clicking a header calls onSort with its key and does not reorder the rows itself", () => {
    const onSort = jest.fn();
    render(<AuditEventTable events={[first, second]} sortState={NEWEST} onSort={onSort} />);
    fireEvent.click(screen.getByRole("button", { name: /Action/ }));
    expect(onSort).toHaveBeenCalledWith("action");
    expect(rowOrder()[0]).toContain("zzz.create");
  });

  it("marks only the controlled sort column's aria-sort", () => {
    render(
      <AuditEventTable
        events={[first, second]}
        sortState={{ key: "action", direction: "asc" }}
        onSort={jest.fn()}
      />,
    );
    expect(screen.getByRole("columnheader", { name: /Action/ })).toHaveAttribute(
      "aria-sort",
      "ascending",
    );
    for (const name of ["Resource", "Actor", "Source", "When"]) {
      expect(screen.getByRole("columnheader", { name: new RegExp(name) })).toHaveAttribute(
        "aria-sort",
        "none",
      );
    }
  });

  it("shows the default sort (When desc) as descending on first paint", () => {
    render(<AuditEventTable events={[first, second]} sortState={NEWEST} onSort={jest.fn()} />);
    expect(screen.getByRole("columnheader", { name: /When/ })).toHaveAttribute(
      "aria-sort",
      "descending",
    );
  });

  it("never shows the retired page-local sort note", () => {
    render(
      <AuditEventTable
        events={[first, second]}
        sortState={{ key: "action", direction: "asc" }}
        onSort={jest.fn()}
      />,
    );
    expect(screen.queryByText("Sorted within this page")).toBeNull();
  });
});
