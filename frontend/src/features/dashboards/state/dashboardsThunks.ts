import { createAsyncThunk } from "@reduxjs/toolkit";
import { isAxiosError } from "axios";

import {
  createDashboard as createDashboardRequest,
  deleteDashboard as deleteDashboardRequest,
  duplicateDashboard as duplicateDashboardRequest,
  exportDashboard as exportDashboardRequest,
  fetchDashboards as fetchDashboardsRequest,
  importDashboard as importDashboardRequest,
  renameDashboard as renameDashboardRequest,
  updateDashboardAppearance as updateDashboardAppearanceRequest,
  repairDashboardLayout as repairDashboardLayoutRequest,
} from "../services/dashboardService";
import { applyDashboardProposal as applyDashboardProposalRequest } from "../services/proposalService";
import { extractErrorMessage } from "../../../services/extractErrorMessage";
import type { RootState } from "../../../store/store";
import type {
  Dashboard,
  DashboardAppearance,
  DashboardLayout,
  DashboardSnapshot,
  DuplicateDashboardResponse,
} from "../types/dashboard";
import type { AppliedProposal, DashboardProposal } from "../types/proposal";
import { deepLinkDashboardId, resolveLoadTarget } from "../tabs/loadTarget";
import { normalizeSavedTabs } from "../tabs/tabTypes";
import { getMostRecentDashboardId, reportIdLess } from "./dashboardsSliceHelpers";

export const fetchDashboards = createAsyncThunk<
  Dashboard[],
  void,
  {
    state: RootState;
    rejectValue: string;
    /** HEL-1624: the dashboard a load selects, computed once the list is in hand (see `resolveLoadTarget`). Absent on an action
     *  built without the thunk, which falls back to the landing default; an explicit `null` is "select nothing" (a stored
     *  empty tab set). */
    fulfilledMeta: { loadTarget?: string | null };
  }
>(
  "dashboards/fetchDashboards",
  async (_, { rejectWithValue, fulfillWithValue, getState }) => {
    try {
      const list = reportIdLess("fetchDashboards", await fetchDashboardsRequest());
      // Read AFTER the await: the user (and so the saved tabs) and the URL are those of the moment the list arrived. The
      // shell that dispatches this renders only for an authenticated user, so `currentUser` is set here in production.
      // A partial store (several component tests mount only the slices they need) has no `auth` slice: read it defensively.
      const auth = getState().auth as RootState["auth"] | undefined;
      const loadTarget = resolveLoadTarget({
        saved: normalizeSavedTabs(auth?.currentUser?.preferences?.dashboardTabs),
        dashboardIds: new Set(list.map((d) => d.id)),
        autoSelectedId: getMostRecentDashboardId(list),
        deepLinkId: deepLinkDashboardId(window.location.pathname),
      });
      return fulfillWithValue(list, { loadTarget });
    } catch {
      return rejectWithValue("Failed to load dashboards.");
    }
  },
  {
    // HEL-503 — widened from a bare `status === "idle"` check (which permanently blocked retry
    // after one failure) to mirror `pipelinesSlice.ts`'s `fetchPipelines` guard: skip only while
    // a fetch is already in flight or has already succeeded, so a caller retrying from `failed`
    // (e.g. `useResourceIndexing.ts`'s palette-open retry, design.md D2) is not silently no-op'd
    // by THIS thunk's own condition after its own status-based guard already decided to retry.
    // Found via `useResourceIndexing.test.tsx`'s dispatch-count assertion going one call short
    // on a real re-open after a real rejected dashboards fetch — not merely a hypothetical.
    condition: (_, { getState }) => {
      const { status } = getState().dashboards;
      return status !== "loading" && status !== "succeeded";
    },
  },
);

export const createDashboard = createAsyncThunk<
  Dashboard,
  { name: string },
  { rejectValue: string }
>("dashboards/createDashboard", async ({ name }, { rejectWithValue }) => {
  try {
    return reportIdLess("createDashboard", await createDashboardRequest(name));
  } catch (err) {
    // HEL-548 D6 — was a fixed `catch { ... }` string, so every downstream
    // "specific message" claim (PanelList's error empty state, DashboardList's
    // banner) was a no-op: `unwrap()` throws this payload as a plain string,
    // and `extractErrorMessage` only reads an `AxiosError`, so extracting at
    // the component always fell back to the same generic sentence. Fixing it
    // at the source — where `err` genuinely IS the Axios error — means both
    // consumers now render what the server actually said.
    return rejectWithValue(extractErrorMessage(err, "Failed to create dashboard."));
  }
});

/** The thunk's own message when the server gave none; a server message (HEL-2083: the image-ownership `400`) replaces it. */
export const APPEARANCE_UPDATE_FALLBACK = "Failed to update dashboard appearance.";

export const updateDashboardAppearance = createAsyncThunk<
  Dashboard,
  { dashboardId: string; appearance: DashboardAppearance },
  { rejectValue: string }
>(
  "dashboards/updateDashboardAppearance",
  async ({ dashboardId, appearance }, { rejectWithValue }) => {
    try {
      return await updateDashboardAppearanceRequest(dashboardId, appearance);
    } catch (error) {
      return rejectWithValue(extractErrorMessage(error, APPEARANCE_UPDATE_FALLBACK));
    }
  },
);

export const deleteDashboard = createAsyncThunk<string, string, { rejectValue: string }>(
  "dashboards/deleteDashboard",
  async (dashboardId, { rejectWithValue }) => {
    try {
      await deleteDashboardRequest(dashboardId);
      return dashboardId;
    } catch {
      return rejectWithValue("Failed to delete dashboard.");
    }
  },
);

export const renameDashboard = createAsyncThunk<
  Dashboard,
  { dashboardId: string; name: string },
  { rejectValue: string }
>("dashboards/renameDashboard", async ({ dashboardId, name }, { rejectWithValue }) => {
  try {
    return await renameDashboardRequest(dashboardId, name);
  } catch {
    return rejectWithValue("Failed to rename dashboard.");
  }
});

/**
 * HEL-1233: the owner's one-time repair of stored-bad breakpoints. `layout` is the POST body (those
 * breakpoints only); `expectedLayout` is the authored layout it was computed from and never goes on
 * the wire. Store class 4 (server truth, see `useLayoutSave.ts`): never touches the undo history or
 * `hasPendingLayout`, and a failure is deliberately silent (no `state.error`, no toast) because the
 * display already shows the render-time repair. Callers log it.
 */
export const repairDashboardLayout = createAsyncThunk<
  Dashboard,
  { dashboardId: string; layout: Partial<DashboardLayout>; expectedLayout: DashboardLayout },
  { rejectValue: string }
>("dashboards/repairDashboardLayout", async ({ dashboardId, layout }, { rejectWithValue }) => {
  try {
    return await repairDashboardLayoutRequest(dashboardId, layout);
  } catch (err) {
    return rejectWithValue(extractErrorMessage(err, "Failed to repair dashboard layout."));
  }
});

export const duplicateDashboard = createAsyncThunk<
  DuplicateDashboardResponse,
  string,
  { rejectValue: string }
>("dashboards/duplicateDashboard", async (dashboardId, { rejectWithValue }) => {
  try {
    const response = await duplicateDashboardRequest(dashboardId);
    reportIdLess("duplicateDashboard", response.dashboard);
    return response;
  } catch {
    return rejectWithValue("Failed to duplicate dashboard.");
  }
});

export const exportDashboard = createAsyncThunk<
  void,
  { dashboardId: string; dashboardName: string },
  { rejectValue: string }
>("dashboards/exportDashboard", async ({ dashboardId, dashboardName }, { rejectWithValue }) => {
  try {
    await exportDashboardRequest(dashboardId, dashboardName);
  } catch {
    return rejectWithValue("Failed to export dashboard.");
  }
});

export const importDashboard = createAsyncThunk<
  DuplicateDashboardResponse,
  DashboardSnapshot,
  { rejectValue: string }
>("dashboards/importDashboard", async (snapshot, { rejectWithValue }) => {
  try {
    const response = await importDashboardRequest(snapshot);
    reportIdLess("importDashboard", response.dashboard);
    return response;
  } catch (err) {
    const serverMessage =
      isAxiosError(err) && typeof err.response?.data?.message === "string"
        ? err.response.data.message
        : null;
    return rejectWithValue(
      serverMessage
        ? `Failed to import dashboard: ${serverMessage}`
        : "Failed to import dashboard.",
    );
  }
});

export const applyProposal = createAsyncThunk<
  AppliedProposal,
  DashboardProposal,
  { rejectValue: string }
>("dashboards/applyProposal", async (proposal, { rejectWithValue }) => {
  try {
    const response = await applyDashboardProposalRequest(proposal);
    reportIdLess("applyProposal", response.dashboard);
    return response;
  } catch (err) {
    const serverMessage =
      isAxiosError(err) && typeof err.response?.data?.message === "string"
        ? err.response.data.message
        : null;
    return rejectWithValue(serverMessage ?? "Failed to apply the proposal.");
  }
});
