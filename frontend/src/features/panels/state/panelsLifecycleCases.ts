import type { ActionReducerMapBuilder } from "@reduxjs/toolkit";

import {
  duplicateDashboard,
  importDashboard,
  updateDashboardLayout,
} from "../../dashboards/state/dashboardsSlice";
import { markDashboardPanelsStale } from "./panelActions";
import { updatePanelGroup } from "./panelGroupThunks";
import {
  createPanel,
  deletePanel,
  duplicatePanel,
  fetchPanels,
  updatePanelAppearance,
  updatePanelDivider,
  updatePanelForm,
  updatePanelImage,
  updatePanelMarkdownContent,
  updatePanelOutputControls,
  updatePanelsBatch,
  updatePanelTextContent,
  updatePanelTitle,
} from "./panelThunks";
import { dropPendingForVanishedPanels } from "./panelsPendingPrune";
import { replacePanelFromServer, withPendingOverlay, type PanelsState } from "./panelsSliceState";

/** The `extraReducers` cases for the panel list, per-panel updates and dashboard duplicate/import (the first
 *  `addCase` group of `panelsSlice`, registered before the page cases, in the original order). */
export function addPanelLifecycleCases(builder: ActionReducerMapBuilder<PanelsState>): void {
  builder
    .addCase(markDashboardPanelsStale, (state, action) => {
      if (state.loadedDashboardId !== action.payload) return;
      state.loadedDashboardId = null;
      state.status = "idle";
      // HEL-548 D1 — record which dashboard this invalidation left
      // "idle", so PanelList can tell this terminal state apart from the
      // pre-dispatch frame (both share loadedDashboardId: null / items: []
      // / status: "idle" otherwise). Cleared by fetchPanels.pending below.
      state.staleDashboardId = action.payload;
    })
    .addCase(fetchPanels.pending, (state, action) => {
      state.status = "loading";
      state.error = null;
      state.loadedDashboardId = action.meta.arg;
      // HEL-548 D1 — a fetch has now been dispatched, so the invalidation
      // record (if any) is stale itself; clearing it here is what lets D2's
      // pre-dispatch-frame condition distinguish "not dispatched yet" from
      // "dispatched, in flight".
      state.staleDashboardId = null;
      // HEL-572 design.md D1 — a dashboard switch (this is the existing
      // dashboard-switch signal `loadedDashboardId` is reset off of)
      // clears every panel's selection wholesale; a same-dashboard
      // refetch (manual refresh) firing this same action is an accepted,
      // harmless over-clear per the ticket's "cleared on panel/dashboard
      // switch" requirement.
      state.interactionState = {};
      // HEL-588 spec.md "switching dashboards clears the cross-filter" —
      // same reset point as interactionState above.
      state.crossFilter = null;
    })
    .addCase(fetchPanels.fulfilled, (state, action) => {
      dropPendingForVanishedPanels(state, action.meta.arg, action.payload);
      // A staged title/appearance is still queued for the next flush: show it on the fresh list too (HEL-2043).
      state.items = action.payload.map((panel) =>
        withPendingOverlay(panel, state.pendingPanelUpdates[panel.id]),
      );
      state.status = "succeeded";
      state.error = null;
      state.itemsOrigin = "network";
      state.loadId = (state.loadId ?? 0) + 1;
    })
    .addCase(fetchPanels.rejected, (state, action) => {
      state.items = [];
      state.status = "failed";
      state.error = action.payload ?? "Failed to load panels.";
    })
    .addCase(updatePanelAppearance.fulfilled, (state, action) => {
      replacePanelFromServer(state, action.payload);
    })
    .addCase(updatePanelTitle.fulfilled, (state, action) => {
      replacePanelFromServer(state, action.payload);
    })
    .addCase(createPanel.rejected, (state, action) => {
      state.error = action.payload ?? "Failed to create panel.";
    })
    .addCase(deletePanel.fulfilled, (state, action) => {
      state.items = state.items.filter((p) => p.id !== action.payload);
      // HEL-572 design.md D1 — a deleted panel's selection (if any) must
      // not linger as an orphaned entry.
      delete state.interactionState[action.payload];
      // HEL-2171 D1 -- its staged edit goes too (a failed delete never reaches here, so that edit stays): the server answers
      // 404 for a whole batch that names a deleted panel.
      delete state.pendingPanelUpdates[action.payload];
      // HEL-588 design.md D2 (design-gate round 1, CR3) — a cross-filter
      // ORIGINATED by the deleted panel must not survive it (spec.md
      // "deleting the originating panel clears the cross-filter"); a
      // cross-filter originated by a DIFFERENT panel is unaffected.
      if (state.crossFilter?.panelId === action.payload) {
        state.crossFilter = null;
      }
    })
    .addCase(duplicatePanel.rejected, (state, action) => {
      state.error = action.payload ?? "Failed to duplicate panel.";
    })
    .addCase(updatePanelTextContent.fulfilled, (state, action) => {
      replacePanelFromServer(state, action.payload);
    })
    .addCase(updatePanelMarkdownContent.fulfilled, (state, action) => {
      replacePanelFromServer(state, action.payload);
    })
    .addCase(updatePanelImage.fulfilled, (state, action) => {
      replacePanelFromServer(state, action.payload);
    })
    .addCase(updatePanelDivider.fulfilled, (state, action) => {
      replacePanelFromServer(state, action.payload);
    })
    .addCase(updatePanelForm.fulfilled, (state, action) => {
      replacePanelFromServer(state, action.payload);
    })
    .addCase(updatePanelGroup.fulfilled, (state, action) => {
      replacePanelFromServer(state, action.payload);
    })
    .addCase(updatePanelOutputControls.fulfilled, (state, action) => {
      replacePanelFromServer(state, action.payload);
    })
    .addCase(updatePanelsBatch.fulfilled, (state, action) => {
      // HEL-1828: `pendingPanelUpdates` still holds the SENT snapshot here (the flush clears it after this reducer),
      // so overlaying it is idempotent for the sent fields and keeps an edit staged during the round trip on screen.
      // Assumes the server stores every staged shape verbatim (title, scalar appearance keys): a future stager
      // sending `null` or a partial `chart` would leave the overlaid value in `items` after `clearSent`, until the
      // panel's next server copy.
      for (const serverPanel of action.payload.panels) replacePanelFromServer(state, serverPanel);
      state.lastSavedAt = Date.now();
      state.panelSaveSeq = (state.panelSaveSeq ?? 0) + 1;
    })
    .addCase(updateDashboardLayout.fulfilled, (state) => {
      // HEL-1657: a layout-only save is a save; `lastSavedAt` is the shared time of either path.
      state.lastSavedAt = Date.now();
    })
    .addCase(duplicateDashboard.fulfilled, (state, action) => {
      state.items = action.payload.panels;
      state.loadedDashboardId = action.payload.dashboard.id;
      state.status = "succeeded";
      state.error = null;
      state.itemsOrigin = "network";
      state.loadId = (state.loadId ?? 0) + 1;
    })
    .addCase(importDashboard.fulfilled, (state, action) => {
      state.items = action.payload.panels;
      state.loadedDashboardId = action.payload.dashboard.id;
      state.status = "succeeded";
      state.error = null;
      state.itemsOrigin = "network";
      state.loadId = (state.loadId ?? 0) + 1;
    });
}
