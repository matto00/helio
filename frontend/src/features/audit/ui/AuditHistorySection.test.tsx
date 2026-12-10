import { fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import * as auditEventService from "../services/auditEventService";
import type { AuditEvent } from "../types/auditEvent";
import { AuditHistorySection } from "./AuditHistorySection";

jest.mock("../services/auditEventService", () => ({
  fetchAuditEvents: jest.fn(),
}));

const fetchAuditEventsMock = jest.mocked(auditEventService.fetchAuditEvents);

const testEvent: AuditEvent = {
  id: "ae-1",
  actorUserId: "u-1",
  actorTokenId: null,
  source: "ui",
  action: "dashboard.create",
  resourceType: "dashboard",
  resourceId: "d-1",
  metadata: {},
  createdAt: "2026-07-01T00:00:00Z",
};

beforeEach(() => {
  fetchAuditEventsMock.mockReset();
});

describe("AuditHistorySection", () => {
  it("shows a loading indicator while the fetch is in flight", () => {
    fetchAuditEventsMock.mockReturnValueOnce(new Promise(() => {}));
    renderWithStore(<AuditHistorySection />);

    expect(screen.getByLabelText("Loading audit history")).toBeInTheDocument();
  });

  it("shows an empty state when the user has zero audit events", async () => {
    fetchAuditEventsMock.mockResolvedValueOnce({ items: [], total: 0, offset: 0, limit: 200 });
    renderWithStore(<AuditHistorySection />);

    expect(await screen.findByText("No audit events yet")).toBeInTheDocument();
  });

  it("shows an error state without crashing when the request fails", async () => {
    fetchAuditEventsMock.mockRejectedValueOnce({
      isAxiosError: true,
      response: { data: { message: "Failed to load audit history." } },
    });
    renderWithStore(<AuditHistorySection />);

    expect(await screen.findByRole("alert")).toHaveTextContent("Failed to load audit history.");
  });

  it("renders rows with human-readable action/actor/source/timestamp", async () => {
    fetchAuditEventsMock.mockResolvedValueOnce({
      items: [testEvent],
      total: 1,
      offset: 0,
      limit: 200,
    });
    renderWithStore(<AuditHistorySection />);

    await waitFor(() => expect(screen.getByText("Created dashboard")).toBeInTheDocument());
    expect(screen.getByText("You (browser)")).toBeInTheDocument();
    expect(screen.getByText("ui")).toBeInTheDocument();
  });

  // Was "shows a truncation caption": the section used to show only the first
  // page with a "Showing latest N of TOTAL" caption. It now pages through the
  // route's own offset/limit, so it shows the range and a pager instead.
  it("requests the first page and shows the range of events shown", async () => {
    fetchAuditEventsMock.mockResolvedValueOnce({
      items: [testEvent],
      total: 1,
      offset: 0,
      limit: 50,
    });
    renderWithStore(<AuditHistorySection />);

    expect(await screen.findByText("1–1 of 1 event")).toBeInTheDocument();
    expect(fetchAuditEventsMock).toHaveBeenCalledWith({}, 0, 50);
    // One page only: no pager.
    expect(screen.queryByRole("navigation", { name: "Audit history pages" })).toBeNull();
  });

  it("pages server-side with Previous/Next when there is more than one page", async () => {
    const page = (offset: number, count: number) =>
      Array.from({ length: count }, (_, i) => ({
        ...testEvent,
        id: `ae-${offset + i}`,
      }));
    fetchAuditEventsMock
      .mockResolvedValueOnce({ items: page(0, 50), total: 120, offset: 0, limit: 50 })
      .mockResolvedValueOnce({ items: page(50, 50), total: 120, offset: 50, limit: 50 })
      .mockResolvedValueOnce({ items: page(0, 50), total: 120, offset: 0, limit: 50 });
    renderWithStore(<AuditHistorySection />);

    expect(await screen.findByText("1–50 of 120 events")).toBeInTheDocument();
    expect(screen.getByText("Page 1 of 3")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Previous" })).toBeDisabled();

    fireEvent.click(screen.getByRole("button", { name: "Next" }));
    expect(await screen.findByText("51–100 of 120 events")).toBeInTheDocument();
    expect(fetchAuditEventsMock).toHaveBeenLastCalledWith({}, 50, 50);
    expect(screen.getByText("Page 2 of 3")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Previous" }));
    expect(await screen.findByText("1–50 of 120 events")).toBeInTheDocument();
    expect(fetchAuditEventsMock).toHaveBeenLastCalledWith({}, 0, 50);
  });

  it("renders no mutation controls (links, or buttons other than column sort headers) in the table", async () => {
    fetchAuditEventsMock.mockResolvedValueOnce({
      items: [testEvent],
      total: 1,
      offset: 0,
      limit: 200,
    });
    renderWithStore(<AuditHistorySection />);

    await waitFor(() => expect(screen.getByText("Created dashboard")).toBeInTheDocument());
    // HEL-1022: column-header sort buttons are the one legitimate button in
    // this presentational table -- they reorder the client-side view, never
    // the underlying audit data, so they don't violate the "no mutation
    // affordance" spec requirement. Every button present must be one of the
    // five sortable column headers.
    const buttons = screen.queryAllByRole("button");
    const labels = buttons.map((b) => b.querySelector("span")?.textContent);
    expect(labels).toEqual(["Action", "Resource", "Actor", "Source", "When"]);
    expect(screen.queryAllByRole("link")).toHaveLength(0);
  });
});
