// HEL-2028: the group write thunks. Every write that changes which panels a group holds first awaits `flushLayout`
// (the desktop grid's promise-returning layout flush), so a staged drag is persisted BEFORE the membership write moves
// the server's layout version; the response's `dashboardLayout` is then adopted with its version, so the next layout
// save carries the current version and never conflicts.

import { createAsyncThunk } from "@reduxjs/toolkit";

import { dashboardLayoutAdopted } from "../../dashboards/state/dashboardsSlice";
import { updatePanelGroup as updatePanelGroupRequest } from "../services/panelService";
import { LAYOUT_FLUSH_FAILED_MESSAGE, flushLayoutNow } from "./layoutFlushRegistry";
import type { GroupPanelConfig, Panel } from "../types/panel";

export interface UpdateGroupArgs {
  dashboardId: string;
  panelId: string;
  config: { members?: GroupPanelConfig["members"]; arrangement?: GroupPanelConfig["arrangement"] };
}

export const updatePanelGroup = createAsyncThunk<Panel, UpdateGroupArgs, { rejectValue: string }>(
  "panels/updatePanelGroup",
  async ({ dashboardId, panelId, config }, { dispatch, rejectWithValue }) => {
    try {
      if (config.members !== undefined && (await flushLayoutNow()) === "failed") {
        return rejectWithValue(LAYOUT_FLUSH_FAILED_MESSAGE);
      }
      const updated = await updatePanelGroupRequest(panelId, config);
      if (updated.dashboardLayout) {
        dispatch(dashboardLayoutAdopted({ dashboardId, ...updated.dashboardLayout }));
      }
      return updated;
    } catch (error) {
      const message = (error as { response?: { data?: { message?: unknown } } }).response?.data
        ?.message;
      return rejectWithValue(typeof message === "string" ? message : "Failed to save the group.");
    }
  },
);
