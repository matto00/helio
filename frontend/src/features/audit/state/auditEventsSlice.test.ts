import { configureStore } from "@reduxjs/toolkit";

import { clearAuth } from "../../auth/state/authSlice";
import { auditEventsReducer, fetchAuditEvents } from "./auditEventsSlice";
import * as auditEventService from "../services/auditEventService";
import type { AuditEvent } from "../types/auditEvent";
import type { AuditSort } from "../types/auditSort";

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

const NEWEST: AuditSort = { key: "createdAt", direction: "desc" };
const BY_ACTION: AuditSort = { key: "action", direction: "asc" };
const arg = (offset = 0, sort: AuditSort = NEWEST) => ({ offset, limit: 50, sort });

beforeEach(() => {
  jest.resetAllMocks();
});

function buildStore() {
  return configureStore({
    reducer: (state: { auditEvents?: ReturnType<typeof auditEventsReducer> } = {}, action) => ({
      auditEvents: clearAuth.match(action)
        ? auditEventsReducer(undefined, action)
        : auditEventsReducer(state.auditEvents, action),
    }),
  });
}

describe("auditEventsSlice reducers", () => {
  it("starts on the default sort with nothing requested", () => {
    const state = auditEventsReducer(undefined, { type: "init" });
    expect(state.sort).toEqual(NEWEST);
    expect(state.requested).toBeNull();
  });

  it("sets loading status and records the requested offset and sort on pending", () => {
    const next = auditEventsReducer(
      undefined,
      fetchAuditEvents.pending("req-1", arg(100, BY_ACTION)),
    );
    expect(next.status).toBe("loading");
    expect(next.error).toBeNull();
    expect(next.requested).toEqual({ offset: 100, sort: BY_ACTION });
  });

  it("populates items, total, offset and the sort of the rows on fulfilled", () => {
    let state = auditEventsReducer(undefined, fetchAuditEvents.pending("req-1", arg(0, BY_ACTION)));
    state = auditEventsReducer(
      state,
      fetchAuditEvents.fulfilled(
        { items: [testEvent], total: 1, offset: 0 },
        "req-1",
        arg(0, BY_ACTION),
      ),
    );
    expect(state.status).toBe("succeeded");
    expect(state.items).toEqual([testEvent]);
    expect(state.total).toBe(1);
    expect(state.sort).toEqual(BY_ACTION);
    expect(state.error).toBeNull();
  });

  it("sets error state when the latest request rejects and keeps the requested sort for Retry", () => {
    let state = auditEventsReducer(undefined, fetchAuditEvents.pending("req-1", arg(0, BY_ACTION)));
    state = auditEventsReducer(
      state,
      fetchAuditEvents.rejected(
        new Error("boom"),
        "req-1",
        arg(0, BY_ACTION),
        "Failed to load audit history.",
      ),
    );
    expect(state.status).toBe("failed");
    expect(state.error).toBe("Failed to load audit history.");
    expect(state.requested).toEqual({ offset: 0, sort: BY_ACTION });
  });

  it("ignores a stale fulfilled response once a newer request is pending", () => {
    let state = auditEventsReducer(undefined, fetchAuditEvents.pending("req-1", arg(0, NEWEST)));
    state = auditEventsReducer(state, fetchAuditEvents.pending("req-2", arg(0, BY_ACTION)));
    state = auditEventsReducer(
      state,
      fetchAuditEvents.fulfilled(
        { items: [testEvent], total: 1, offset: 0 },
        "req-1",
        arg(0, NEWEST),
      ),
    );
    expect(state.items).toEqual([]);
    expect(state.status).toBe("loading");
    expect(state.sort).toEqual(NEWEST);
  });

  it("ignores a stale rejected response once a newer request is pending", () => {
    let state = auditEventsReducer(undefined, fetchAuditEvents.pending("req-1", arg(0)));
    state = auditEventsReducer(state, fetchAuditEvents.pending("req-2", arg(0, BY_ACTION)));
    state = auditEventsReducer(
      state,
      fetchAuditEvents.rejected(new Error("x"), "req-1", arg(0), "stale"),
    );
    expect(state.status).toBe("loading");
    expect(state.error).toBeNull();
  });

  it("drops a fulfilled action no pending request recorded (initial state)", () => {
    const state = auditEventsReducer(
      undefined,
      fetchAuditEvents.fulfilled({ items: [testEvent], total: 1, offset: 0 }, "req-x", arg()),
    );
    expect(state.items).toEqual([]);
    expect(state.status).toBe("idle");
  });
});

describe("fetchAuditEvents thunk", () => {
  it("dispatches fulfilled with items/total on success and sends the sort", async () => {
    fetchAuditEventsMock.mockResolvedValue({ items: [testEvent], total: 1, offset: 0, limit: 50 });
    const store = buildStore();

    await store.dispatch(fetchAuditEvents(arg(0, BY_ACTION)));

    expect(fetchAuditEventsMock).toHaveBeenCalledWith({}, 0, 50, BY_ACTION);
    expect(store.getState().auditEvents.status).toBe("succeeded");
    expect(store.getState().auditEvents.items).toEqual([testEvent]);
    expect(store.getState().auditEvents.sort).toEqual(BY_ACTION);
  });

  it("fetches the requested page and records its offset", async () => {
    fetchAuditEventsMock.mockResolvedValue({
      items: [testEvent],
      total: 120,
      offset: 50,
      limit: 50,
    });
    const store = buildStore();

    await store.dispatch(fetchAuditEvents(arg(50)));

    expect(fetchAuditEventsMock).toHaveBeenCalledWith({}, 50, 50, NEWEST);
    expect(store.getState().auditEvents.offset).toBe(50);
    expect(store.getState().auditEvents.total).toBe(120);
  });

  it("dispatches an empty result without error when the user has zero events", async () => {
    fetchAuditEventsMock.mockResolvedValue({ items: [], total: 0, offset: 0, limit: 50 });
    const store = buildStore();

    await store.dispatch(fetchAuditEvents(arg()));

    expect(store.getState().auditEvents.status).toBe("succeeded");
    expect(store.getState().auditEvents.items).toEqual([]);
    expect(store.getState().auditEvents.error).toBeNull();
  });

  it("dispatches rejected with the extracted error message on failure", async () => {
    fetchAuditEventsMock.mockRejectedValue({
      isAxiosError: true,
      response: { data: { message: "Unauthorized" } },
    });
    const store = buildStore();

    await store.dispatch(fetchAuditEvents(arg()));

    expect(store.getState().auditEvents.status).toBe("failed");
    expect(store.getState().auditEvents.error).toBe("Unauthorized");
  });

  it("falls back to a generic error message when the failure isn't an axios error", async () => {
    fetchAuditEventsMock.mockRejectedValue(new Error("network down"));
    const store = buildStore();

    await store.dispatch(fetchAuditEvents(arg()));

    expect(store.getState().auditEvents.error).toBe("Failed to load audit history.");
  });

  it("applies only the response of the most recent request (rapid sort clicks)", async () => {
    let resolveFirst: (v: unknown) => void = () => undefined;
    fetchAuditEventsMock
      .mockReturnValueOnce(new Promise((r) => (resolveFirst = r)) as never)
      .mockResolvedValueOnce({
        items: [{ ...testEvent, id: "second" }],
        total: 1,
        offset: 0,
        limit: 50,
      });
    const store = buildStore();

    const first = store.dispatch(fetchAuditEvents(arg(0, NEWEST)));
    await store.dispatch(fetchAuditEvents(arg(0, BY_ACTION)));
    resolveFirst({ items: [{ ...testEvent, id: "first" }], total: 1, offset: 0, limit: 50 });
    await first;

    expect(store.getState().auditEvents.items.map((e) => e.id)).toEqual(["second"]);
    expect(store.getState().auditEvents.sort).toEqual(BY_ACTION);
  });

  it("pending(A) -> clearAuth -> fulfilled(A) leaves the initial state (user A's late response never reaches user B)", () => {
    const store = buildStore();
    store.dispatch(fetchAuditEvents.pending("req-A", arg(0, BY_ACTION)));
    store.dispatch(clearAuth());
    store.dispatch(
      fetchAuditEvents.fulfilled(
        { items: [testEvent], total: 1, offset: 0 },
        "req-A",
        arg(0, BY_ACTION),
      ),
    );
    expect(store.getState().auditEvents).toEqual(auditEventsReducer(undefined, { type: "init" }));
  });
});
