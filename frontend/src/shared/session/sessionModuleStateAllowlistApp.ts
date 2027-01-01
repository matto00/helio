/** First part of `MODULE_STATE_NOT_USER_DATA` (`app/` through `features/panels/`), in the original order. */
export const MODULE_STATE_NOT_USER_DATA_APP: readonly { id: string; reason: string }[] = [
  {
    id: "app/dashboardMeta/DashboardMetaRow.tsx#NO_PANELS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "app/dashboardMeta/DashboardRefreshLine.tsx#NO_PANELS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "app/shell/contextListLayout.ts#pendingFocus",
    reason: "One-shot focus target for the context list (a DOM focus hint); holds no user data.",
  },
  {
    id: "features/ask/ui/AskAnswerCard.tsx#NO_PANELS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/dashboards/state/dashboardFoldersSlice.ts#previousFilings",
    reason:
      "Per-request bookkeeping for a folder move, emptied by the slice's own settle and by the root reducer reset; holds only ids between a move's pending and settle.",
  },
  {
    id: "features/dashboards/tabs/warm/clearWarmHook.ts#hook",
    reason: "Function pointer registered by the warm cache; holds no user data.",
  },
  {
    id: "features/dashboards/ui/DashboardChipRow.tsx#sessionOrder",
    reason:
      "User-keyed by design: the stored order carries its userId and is ignored for any other user.",
  },
  {
    id: "features/dashboards/ui/ProposalReviewBody.tsx#DATA_PANEL_TYPES",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/panels/history/metricComparisonStore.ts#listeners",
    reason:
      "Subscriber set kept across sign-out on purpose (design D3): a mounted consumer must still receive the next user's loads.",
  },
  {
    id: "features/panels/history/outputHistoryCache.ts#forgottenCount",
    reason: "Monotonic id or epoch counter; holds no user data.",
  },
  {
    id: "features/panels/history/outputHistoryCache.ts#listeners",
    reason:
      "Subscriber set kept across sign-out on purpose (design D3): a mounted consumer must still receive the next user's loads.",
  },
  {
    id: "features/panels/hooks/useCrossFilterServerOps.ts#NO_CONTROLS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/panels/insight/insightChromeStore.ts#listeners",
    reason:
      "Subscriber set kept across sign-out on purpose (design D3): a mounted consumer must still receive the next user's loads.",
  },
  {
    id: "features/panels/provenance/provenanceCache.ts#invalidationListeners",
    reason:
      "Subscriber set kept across sign-out on purpose (design D3): a mounted consumer must still receive the next user's loads.",
  },
  {
    id: "features/panels/provenance/provenanceCache.ts#listeners",
    reason:
      "Subscriber set kept across sign-out on purpose (design D3): a mounted consumer must still receive the next user's loads.",
  },
  {
    id: "services/runReadBatch.ts#idleListeners",
    reason: "Subscriber set (the announce gate's, registered once at load); holds no user data.",
  },
  {
    id: "services/updatesDelayed.ts#listeners",
    reason:
      "Subscriber set kept across sign-out on purpose (design D3): a mounted consumer must still receive the next user's loads.",
  },
  {
    id: "services/runFinished.ts#listeners",
    reason:
      "Subscriber set kept across sign-out on purpose (design D3): a mounted consumer must still hear the next user's runs.",
  },
  {
    id: "features/panels/services/pipelineRunRecord.ts#TERMINAL_STATUSES",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/panels/services/pipelineRunFanout.ts#entries",
    reason:
      "Live SSE subscriptions ref-counted by mounted cards and closed on unmount; holds connections, not cached data.",
  },
  {
    id: "features/panels/state/filterCapabilitiesStore.ts#listeners",
    reason:
      "Subscriber set kept across sign-out on purpose (design D3): a mounted consumer must still receive the next user's loads.",
  },
  {
    id: "features/panels/state/formUploadConfig.ts#ALLOWED_EXTENSIONS",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/panels/state/layoutFlushRegistry.ts#current",
    reason:
      "Function pointer of the mounted desktop grid's layout flush, cleared when that grid unmounts; holds no user data.",
  },
  {
    id: "features/panels/state/outputRefreshDelivered.ts#refreshCounter",
    reason:
      "A monotonic number handed to Output objects an apply re-read delivered; holds no user data.",
  },
  {
    id: "features/panels/state/outputRefreshDelivered.ts#refreshDelivered",
    reason:
      "Weak identity numbers of Output objects an apply re-read delivered; holds no user data.",
  },
  {
    id: "features/panels/state/outputSettingsSaved.ts#writeThrough",
    reason:
      "Function pointer the Output metadata cache registers once at module load; holds no user data.",
  },
  {
    id: "features/patchSets/state/editsApplied.ts#listeners",
    reason: "Function pointers of the mounted screens that follow an apply; holds no user data.",
  },
  {
    id: "features/panels/state/outputLive.ts#liveListeners",
    reason: 'Function pointers of the mounted "Live" badges; holds no user data.',
  },
  {
    id: "features/panels/state/outputFreshness.ts#refreshListeners",
    reason: "Function pointers of the mounted panels' Output re-read; holds no user data.",
  },
  {
    id: "features/panels/state/outputFreshness.ts#resetHooks",
    reason: "Function pointers of the freshness subscribers; holds no user data.",
  },
  {
    id: "features/panels/state/panelStatusStore.ts#visibilityHooked",
    reason: "Flag for a document visibility listener; holds no user data.",
  },
  {
    id: "features/panels/state/restoreMarkers.ts#serial",
    reason: "Monotonic id or epoch counter; holds no user data.",
  },
  {
    id: "features/panels/ui/PanelCardBody.tsx#EMPTY_CONTROLS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/panels/ui/PanelFullscreenOverlay.tsx#EMPTY_CONTROLS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/panels/ui/barCategoryLabels.ts#formatters",
    reason:
      "Cache of pure label-wrapping functions keyed by (characters per line, lines); holds no user data.",
  },
  {
    id: "features/panels/ui/detailModal/usePanelDetailData.ts#EMPTY_CONTROLS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/panels/ui/editors/useFormEditorState.ts#nextRowIdCounter",
    reason: "Monotonic id or epoch counter; holds no user data.",
  },
  {
    id: "features/panels/ui/renderers/chartPanelModule.ts#pending",
    reason: "Promise of the lazily loaded chart code chunk; holds no user data.",
  },
];
