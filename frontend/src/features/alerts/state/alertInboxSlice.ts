import { createAsyncThunk, createSlice, type PayloadAction } from "@reduxjs/toolkit";

import { getSessionEpoch } from "../../../shared/session/sessionEpoch";
import {
  dismissAlert,
  fetchAlerts,
  markAlertRead,
  markAllAlertsRead,
} from "../services/alertsService";
import type { AlertInboxItem, AlertInboxList, AlertInboxStatus } from "../types/alert";
import { updateLastAlertUnread } from "./lastAlertStatus";

export interface AlertInboxState {
  unread: number;
  /** Moves when the background check sees a count this client did not cause, or claims a new alert: the open page then
   *  reads again. */
  revision: number;
  items: AlertInboxItem[];
  nextCursor: string | null;
  status: "idle" | "loading" | "succeeded" | "failed";
  loadingOlder: boolean;
  /** Dismissed here, by entry and delivery time, so a late answer cannot bring one back. */
  dismissed: Record<string, true>;
}

const initialState: AlertInboxState = {
  unread: 0,
  revision: 0,
  items: [],
  nextCursor: null,
  status: "idle",
  loadingOlder: false,
  dismissed: {},
};

type Root = { alertInbox: AlertInboxState };

// The same event is delivered anew when its snooze ends, so the time is part of the key.
const keyOf = (item: AlertInboxItem) => `${item.eventId}|${item.deliveredAt}`;

export const loadAlerts = createAsyncThunk("alertInbox/load", () => fetchAlerts(null));

export const loadOlderAlerts = createAsyncThunk<AlertInboxList, void, { state: Root }>(
  "alertInbox/loadOlder",
  (_, { getState }) => fetchAlerts(getState().alertInbox.nextCursor),
  {
    condition: (_, { getState }) => {
      const { nextCursor, loadingOlder } = getState().alertInbox;
      return nextCursor !== null && !loadingOlder;
    },
  },
);

/** Also keeps the answered count for the next page load, unless the session ended while it was on its way. */
async function ownAction(request: Promise<AlertInboxStatus>): Promise<AlertInboxStatus> {
  const epoch = getSessionEpoch();
  const status = await request;
  if (epoch === getSessionEpoch() && typeof status?.unread === "number") {
    updateLastAlertUnread(status.unread);
  }
  return status;
}

export const markRead = createAsyncThunk<AlertInboxStatus, string>(
  "alertInbox/markRead",
  (eventId) => ownAction(markAlertRead(eventId)),
);

export const dismiss = createAsyncThunk<AlertInboxStatus, AlertInboxItem>(
  "alertInbox/dismiss",
  (item) => ownAction(dismissAlert(item.eventId)),
);

export const markAllRead = createAsyncThunk<
  AlertInboxStatus,
  { upTo: string; ids: readonly string[] }
>("alertInbox/markAllRead", ({ upTo }) => ownAction(markAllAlertsRead(upTo)));

/** The new first page, followed by the older entries already shown. */
function mergeFirstPage(state: AlertInboxState, page: AlertInboxList): void {
  const first = page.items.filter((item) => !state.dismissed[keyOf(item)]);
  const last = page.items.at(-1);
  const at = last ? state.items.findIndex((item) => item.eventId === last.eventId) : -1;
  const ids = new Set(first.map((item) => item.eventId));
  const older =
    page.nextCursor !== undefined && at >= 0
      ? state.items.slice(at + 1).filter((item) => !ids.has(item.eventId))
      : [];
  state.items = [...first, ...older];
  if (older.length === 0) state.nextCursor = page.nextCursor ?? null;
}

function setRead(state: AlertInboxState, ids: readonly string[], read: boolean): void {
  for (const item of state.items) {
    if (ids.includes(item.eventId)) item.read = read;
  }
}

const alertInboxSlice = createSlice({
  name: "alertInbox",
  initialState,
  reducers: {
    unreadReported(state, action: PayloadAction<number>) {
      if (action.payload === state.unread) return;
      state.unread = action.payload;
      state.revision += 1;
    },
    /** A claim returned an alert. The count can be unchanged (one read elsewhere, one new), so the list is read anyway. */
    alertsClaimed(state) {
      state.revision += 1;
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(loadAlerts.pending, (state) => {
        state.status = "loading";
      })
      .addCase(loadAlerts.fulfilled, (state, action) => {
        state.status = "succeeded";
        mergeFirstPage(state, action.payload);
      })
      .addCase(loadAlerts.rejected, (state) => {
        state.status = "failed";
      })
      .addCase(loadOlderAlerts.pending, (state) => {
        state.loadingOlder = true;
      })
      .addCase(loadOlderAlerts.fulfilled, (state, action) => {
        state.loadingOlder = false;
        const shown = new Set(state.items.map((item) => item.eventId));
        state.items.push(
          ...action.payload.items.filter(
            (item) => !shown.has(item.eventId) && !state.dismissed[keyOf(item)],
          ),
        );
        state.nextCursor = action.payload.nextCursor ?? null;
      })
      .addCase(loadOlderAlerts.rejected, (state) => {
        state.loadingOlder = false;
      })
      .addCase(markRead.pending, (state, action) => {
        setRead(state, [action.meta.arg], true);
      })
      .addCase(markRead.fulfilled, (state, action) => {
        state.unread = action.payload.unread;
      })
      .addCase(markRead.rejected, (state, action) => {
        setRead(state, [action.meta.arg], false);
      })
      .addCase(dismiss.pending, (state, action) => {
        state.dismissed[keyOf(action.meta.arg)] = true;
        state.items = state.items.filter((item) => item.eventId !== action.meta.arg.eventId);
      })
      .addCase(dismiss.fulfilled, (state, action) => {
        state.unread = action.payload.unread;
      })
      .addCase(dismiss.rejected, (state, action) => {
        const item = action.meta.arg;
        delete state.dismissed[keyOf(item)];
        if (state.items.some((other) => other.eventId === item.eventId)) return;
        // Back in its place: newest delivered first.
        const at = state.items.findIndex(
          (other) => Date.parse(other.deliveredAt) < Date.parse(item.deliveredAt),
        );
        state.items.splice(at < 0 ? state.items.length : at, 0, item);
      })
      .addCase(markAllRead.pending, (state, action) => {
        setRead(state, action.meta.arg.ids, true);
      })
      .addCase(markAllRead.fulfilled, (state, action) => {
        state.unread = action.payload.unread;
      })
      .addCase(markAllRead.rejected, (state, action) => {
        setRead(state, action.meta.arg.ids, false);
      });
  },
});

export const { unreadReported, alertsClaimed } = alertInboxSlice.actions;
export const alertInboxReducer = alertInboxSlice.reducer;
