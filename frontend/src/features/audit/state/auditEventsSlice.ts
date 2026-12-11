import { createAsyncThunk, createSlice } from "@reduxjs/toolkit";
import { isAxiosError } from "axios";

import { fetchAuditEvents as fetchAuditEventsRequest } from "../services/auditEventService";
import type { AuditEvent } from "../types/auditEvent";
import { DEFAULT_AUDIT_SORT, type AuditSort } from "../types/auditSort";

/** Matches `pipelinesSlice.ts`'s existing error-extraction
 *  pattern: the backend's `ErrorResponse(message)` always uses the `message`
 *  field name. Duplicated per-slice rather than extracted to a shared
 *  helper, matching existing house style (design.md D2). */
function extractErrorMessage(err: unknown, fallback: string): string {
  if (isAxiosError(err) && typeof err.response?.data?.message === "string") {
    return err.response.data.message;
  }
  return fallback;
}

/** The page and sort of the most recent request (HEL-2047 D7 (ii)): what Retry re-sends. */
interface RequestedPage {
  offset: number;
  sort: AuditSort;
}

interface AuditEventsState {
  items: AuditEvent[];
  total: number;
  /** Offset of the page `items` holds (the response envelope's echo). */
  offset: number;
  /** The sort `items` is ordered by (the server's order; the table does no sorting of its own). */
  sort: AuditSort;
  /** The latest request's page and sort, set at `pending`; `null` before any request. */
  requested: RequestedPage | null;
  /** `requestId` of the latest pending request. A fulfilled/rejected action is applied only when its id equals this, so
   *  a slow earlier response never overwrites a newer one and, since `clearAuth` resets the slice to `null`, a late
   *  response of a signed-out user never reaches the next user (HEL-2047 D7). */
  latestRequestId: string | null;
  status: "idle" | "loading" | "succeeded" | "failed";
  error: string | null;
}

const initialState: AuditEventsState = {
  items: [],
  total: 0,
  offset: 0,
  sort: DEFAULT_AUDIT_SORT,
  requested: null,
  latestRequestId: null,
  status: "idle",
  error: null,
};

interface AuditPageRequest {
  offset: number;
  limit: number;
  sort: AuditSort;
}

/** One page of `GET /api/audit-events`, no filters, sorted by the server across all of the user's events (HEL-2047).
 *  The route pages server-side (`offset`/`limit`); the Settings table steps through it with Prev/Next and re-fetches
 *  page 1 when a header is clicked. `total` from the response envelope drives the "first–last of TOTAL" range. */
export const fetchAuditEvents = createAsyncThunk<
  { items: AuditEvent[]; total: number; offset?: number },
  AuditPageRequest,
  { rejectValue: string }
>("auditEvents/fetchAuditEvents", async ({ offset, limit, sort }, { rejectWithValue }) => {
  try {
    const result = await fetchAuditEventsRequest({}, offset, limit, sort);
    return { items: result.items, total: result.total, offset: result.offset };
  } catch (err: unknown) {
    return rejectWithValue(extractErrorMessage(err, "Failed to load audit history."));
  }
});

const auditEventsSlice = createSlice({
  name: "auditEvents",
  initialState,
  reducers: {},
  extraReducers: (builder) => {
    builder
      .addCase(fetchAuditEvents.pending, (state, action) => {
        state.status = "loading";
        state.error = null;
        state.latestRequestId = action.meta.requestId;
        state.requested = { offset: action.meta.arg.offset, sort: action.meta.arg.sort };
      })
      .addCase(fetchAuditEvents.fulfilled, (state, action) => {
        if (action.meta.requestId !== state.latestRequestId) return;
        state.items = action.payload.items;
        state.total = action.payload.total;
        state.offset = action.payload.offset ?? action.meta.arg.offset;
        state.sort = action.meta.arg.sort;
        state.status = "succeeded";
        state.error = null;
      })
      .addCase(fetchAuditEvents.rejected, (state, action) => {
        if (action.meta.requestId !== state.latestRequestId) return;
        state.status = "failed";
        state.error = action.payload ?? "Failed to load audit history.";
      });
  },
});

export type { AuditEventsState };
export const auditEventsReducer = auditEventsSlice.reducer;
