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

  // HEL-2075: layout itself is proved in e2e/hel2075 (jsdom has no layout); this pins the markup it relies on.
  it("renders the resource id and the token id as their own focusable, titled elements with the full text", () => {
    const resourceId = "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d";
    const tokenId = "5e6f7a8b-9c0d-4e1f-a2b3-c4d5e6f7a8b9";
    render(
      <AuditEventTable
        events={[event({ resourceId, actorTokenId: tokenId, source: "pat" })]}
        sortState={NEWEST}
        onSort={jest.fn()}
      />,
    );
    for (const id of [resourceId, tokenId]) {
      const el = screen.getByText(id);
      expect(el.tagName).toBe("SPAN");
      expect(el).toHaveClass("audit-event-table__id");
      expect(el).toHaveAttribute("title", id);
      expect(el).toHaveAttribute("tabindex", "0");
    }
  });

  // HEL-2125: the scroll itself is proved in e2e/hel2125 (jsdom has no layout); this pins the call it makes.
  describe("scrolling a focused id into view", () => {
    const resourceId = "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d";
    const tokenId = "5e6f7a8b-9c0d-4e1f-a2b3-c4d5e6f7a8b9";
    const renderWithIds = () =>
      render(
        <AuditEventTable
          events={[event({ resourceId, actorTokenId: tokenId, source: "pat" })]}
          sortState={NEWEST}
          onSort={jest.fn()}
        />,
      );

    afterEach(() => {
      // jsdom has no scrollIntoView: remove the stub so the "absent" test below sees the real shape.
      delete (Element.prototype as { scrollIntoView?: unknown }).scrollIntoView;
    });

    it("scrolls each id into view, nearest on both axes, when it takes focus", () => {
      const scrollIntoView = jest.fn();
      Element.prototype.scrollIntoView = scrollIntoView;
      renderWithIds();
      for (const id of [resourceId, tokenId]) {
        scrollIntoView.mockClear();
        fireEvent.focus(screen.getByText(id));
        expect(scrollIntoView).toHaveBeenCalledTimes(1);
        expect(scrollIntoView).toHaveBeenCalledWith({ block: "nearest", inline: "nearest" });
      }
    });

    it("takes focus without throwing where scrollIntoView does not exist", () => {
      renderWithIds();
      expect(Element.prototype.scrollIntoView).toBeUndefined();
      for (const id of [resourceId, tokenId]) {
        expect(() => fireEvent.focus(screen.getByText(id))).not.toThrow();
      }
    });
  });

  it("renders no id element, and no tab stop, for an event without a resource id", () => {
    render(
      <AuditEventTable
        events={[event({ resourceId: null })]}
        sortState={NEWEST}
        onSort={jest.fn()}
      />,
    );
    expect(document.querySelector(".audit-event-table__id")).toBeNull();
  });

  it("gives every header a width modifier class", () => {
    render(<AuditEventTable events={[first]} sortState={NEWEST} onSort={jest.fn()} />);
    for (const key of ["action", "resource", "actor", "source", "when"]) {
      expect(document.querySelector(`.audit-event-table__th--${key}`)).not.toBeNull();
    }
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
