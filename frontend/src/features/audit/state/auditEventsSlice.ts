import { createAsyncThunk, createSlice } from "@reduxjs/toolkit";
import { isAxiosError } from "axios";

import { fetchAuditEvents as fetchAuditEventsRequest } from "../services/auditEventService";
import type { AuditEvent } from "../types/auditEvent";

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

interface AuditEventsState {
  items: AuditEvent[];
  total: number;
  /** Offset of the page `items` holds (the response envelope's echo). */
  offset: number;
  status: "idle" | "loading" | "succeeded" | "failed";
  error: string | null;
}

const initialState: AuditEventsState = {
  items: [],
  total: 0,
  offset: 0,
  status: "idle",
  error: null,
};

/** One page of `GET /api/audit-events`, no filters. The route already pages server-side (`offset`/`limit`, newest
 *  first); the Settings table steps through it with Prev/Next. Called with no argument it fetches the server's
 *  default page (offset 0, `Page.Default`), as v1 did (design.md Decision 6b). `total` from the response envelope
 *  drives the "first–last of TOTAL" range. */
export const fetchAuditEvents = createAsyncThunk<
  { items: AuditEvent[]; total: number; offset?: number },
  { offset: number; limit: number } | void,
  { rejectValue: string }
>("auditEvents/fetchAuditEvents", async (page, { rejectWithValue }) => {
  try {
    const result = page
      ? await fetchAuditEventsRequest({}, page.offset, page.limit)
      : await fetchAuditEventsRequest();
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
      .addCase(fetchAuditEvents.pending, (state) => {
        state.status = "loading";
        state.error = null;
      })
      .addCase(fetchAuditEvents.fulfilled, (state, action) => {
        state.items = action.payload.items;
        state.total = action.payload.total;
        state.offset = action.payload.offset ?? 0;
        state.status = "succeeded";
        state.error = null;
      })
      .addCase(fetchAuditEvents.rejected, (state, action) => {
        state.status = "failed";
        state.error = action.payload ?? "Failed to load audit history.";
      });
  },
});

export type { AuditEventsState };
export const auditEventsReducer = auditEventsSlice.reducer;
