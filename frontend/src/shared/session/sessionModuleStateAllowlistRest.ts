/** Second part of `MODULE_STATE_NOT_USER_DATA` (`features/pipelines/` onwards), in the original order. */
export const MODULE_STATE_NOT_USER_DATA_REST: readonly { id: string; reason: string }[] = [
  {
    id: "features/pipelines/evaluator/evaluatePipeline.ts#LIST_PRODUCERS",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/pipelines/evaluator/expression/compile.ts#cache",
    reason: "Memo of parsed expressions keyed by expression text; holds no row data.",
  },
  {
    id: "features/pipelines/evaluator/expression/interpreter.ts#TEXT_ARG_FUNCTIONS",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/pipelines/evaluator/expression/parser.ts#KEYWORDS",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/pipelines/evaluator/javaRegexClass.ts#ESCAPED_META",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/pipelines/evaluator/javaRegexClass.ts#SIMPLE_ESCAPES",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/pipelines/evaluator/javaRegex.ts#cache",
    reason: "Memo of translated regular expressions keyed by pattern text; holds no row data.",
  },
  {
    id: "features/pipelines/evaluator/regexInputCost.ts#bmpTables",
    reason:
      "Memo of character-class membership tables keyed by compiled pattern ranges; holds no row data.",
  },
  {
    id: "features/pipelines/evaluator/scalaGroup.ts#f32",
    reason: "Scratch buffer for number bit-casting; holds no user data.",
  },
  {
    id: "features/pipelines/evaluator/scalaGroup.ts#f64",
    reason: "Scratch buffer for number bit-casting; holds no user data.",
  },
  {
    id: "features/pipelines/evaluator/scalaGroup.ts#i32of32",
    reason: "Scratch buffer for number bit-casting; holds no user data.",
  },
  {
    id: "features/pipelines/evaluator/scalaGroup.ts#u32of64",
    reason: "Scratch buffer for number bit-casting; holds no user data.",
  },
  {
    id: "features/pipelines/evaluator/steps/exactSum.ts#bits",
    reason: "Scratch buffer for number bit-casting; holds no user data.",
  },
  {
    id: "features/pipelines/evaluator/steps/exactSum.ts#f64",
    reason: "Scratch buffer for number bit-casting; holds no user data.",
  },
  {
    id: "features/pipelines/evaluator/steps/window.ts#FIELD_REQUIRED",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/pipelines/hooks/usePipelineAnalyzeLookups.ts#EMPTY_ANALYZE_COLUMNS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/pipelines/hooks/usePipelineAnalyzeLookups.ts#EMPTY_ANALYZE_SCHEMA",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/pipelines/hooks/usePipelineAnalyzeLookups.ts#EMPTY_ANALYZE_WARNINGS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/pipelines/hooks/usePipelineDetailPage.ts#EMPTY_ROOTS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/pipelines/hooks/usePipelineDraftFrames.ts#NO_SOURCES",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/pipelines/hooks/usePipelineRunEvents.ts#TERMINAL_STATUSES",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/pipelines/hooks/useRunHistory.ts#NO_RUNS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/pipelines/hooks/useRunHistory.ts#openTokenCounter",
    reason: "Monotonic id or epoch counter; holds no user data.",
  },
  {
    id: "features/pipelines/hooks/useSavedOutputRows.ts#listeners",
    reason:
      "Subscriber set kept across sign-out on purpose (design D3): a mounted consumer must still receive the next user's loads.",
  },
  {
    id: "features/pipelines/services/draftPreviewCaps.ts#encoder",
    reason: "Stateless TextEncoder used to measure request size; holds no user data.",
  },
  {
    id: "features/pipelines/services/draftPreviewTestSupport.ts#encoder",
    reason: "Stateless TextEncoder in test support code; holds no user data.",
  },
  {
    id: "features/pipelines/state/draftEvaluation.ts#columnTypeCache",
    reason:
      "WeakMap memo keyed by frame object identity; unreachable once the reset slice state drops the frames.",
  },
  {
    id: "features/pipelines/state/draftPreviewRequest.ts#encoded",
    reason:
      "WeakMap memo keyed by frame object identity; unreachable once the reset slice state drops the frames.",
  },
  {
    id: "features/pipelines/state/draftPreviewRequest.ts#frameIds",
    reason:
      "WeakMap memo keyed by frame object identity; unreachable once the reset slice state drops the frames.",
  },
  {
    id: "features/pipelines/state/draftPreviewRequest.ts#nextFrameId",
    reason: "Monotonic id or epoch counter; holds no user data.",
  },
  {
    id: "features/pipelines/state/outputsSlice.ts#EMPTY_OUTPUTS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/pipelines/state/stepNarrowing.ts#AI_STEP_KINDS",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/pipelines/state/stepNarrowing.ts#stepCounter",
    reason: "Monotonic id or epoch counter; holds no user data.",
  },
  {
    id: "features/pipelines/ui/StepCardFocused.tsx#EMPTY_ALL_STEPS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/pipelines/ui/StepOpEditor.tsx#EMPTY_ALL_STEPS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/pipelines/ui/outputEditor/useOutputKindState.ts#NO_IDS",
    reason:
      "Shared empty-array constant for referential stability; never mutated and holds no data.",
  },
  {
    id: "features/pipelines/ui/stepConfigs/AggregateConfig.tsx#NUMERIC_TYPES",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/pipelines/ui/stepConfigs/FilterConfig.tsx#NUMERIC_TYPES",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/pipelines/ui/stepConfigs/FilterConfig.tsx#UNARY_OPERATORS",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/proposals/ui/CombinedProposalReview.tsx#DATA_PANEL_TYPES",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/settings/ui/PreferencesEditor.tsx#rowIdCounter",
    reason: "Monotonic id or epoch counter; holds no user data.",
  },
  {
    id: "features/sources/hooks/sourceReadFailures.ts#listeners",
    reason:
      "Subscriptions of mounted components, removed on unmount (HEL-2283); holds callbacks, not user data.",
  },
  {
    id: "features/sources/hooks/useRestSourceForm.ts#BODIED_METHODS",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "features/sources/state/sourceSamplesSlice.ts#decoded",
    reason:
      "WeakMap memo keyed by frame object identity; unreachable once the reset slice state drops the frames.",
  },
  {
    id: "features/sources/ui/FieldDeclarationTable.tsx#nextRowId",
    reason: "Monotonic id or epoch counter; holds no user data.",
  },
  {
    id: "features/sources/utils/csvSourceCreate.ts#csvLimitsPromise",
    reason: "The backend's CSV caps (server configuration, not tier- or user-dependent).",
  },
  {
    id: "features/telemetry/firstDashboardFlag.ts#pending",
    reason: "User-keyed by design: a set of user ids with an undelivered first-dashboard event.",
  },
  {
    id: "features/telemetry/track.ts#currentUserId",
    reason:
      "User-keyed by design: queued events carry their userId and flush drops other users' events, so clearing would lose undelivered events.",
  },
  {
    id: "features/telemetry/track.ts#flushTimer",
    reason:
      "User-keyed by design: queued events carry their userId and flush drops other users' events, so clearing would lose undelivered events.",
  },
  {
    id: "features/telemetry/track.ts#flushing",
    reason:
      "User-keyed by design: queued events carry their userId and flush drops other users' events, so clearing would lose undelivered events.",
  },
  {
    id: "features/telemetry/track.ts#listenersInstalled",
    reason:
      "User-keyed by design: queued events carry their userId and flush drops other users' events, so clearing would lose undelivered events.",
  },
  {
    id: "features/telemetry/track.ts#queue",
    reason:
      "User-keyed by design: queued events carry their userId and flush drops other users' events, so clearing would lose undelivered events.",
  },
  {
    id: "features/telemetry/track.ts#rejectionLogged",
    reason:
      "User-keyed by design: queued events carry their userId and flush drops other users' events, so clearing would lose undelivered events.",
  },
  {
    id: "features/telemetry/track.ts#warned",
    reason:
      "User-keyed by design: queued events carry their userId and flush drops other users' events, so clearing would lose undelivered events.",
  },
  {
    id: "features/toasts/state/toastsSlice.ts#nextId",
    reason: "Monotonic id or epoch counter; holds no user data.",
  },
  {
    id: "hooks/useNow.ts#tickers",
    reason: "Shared interval tickers keyed by period; hold timers, not user data.",
  },
  {
    id: "shared/chrome/rowDeleteFocus.ts#mode",
    reason:
      "Focus bookkeeping for the row-delete gesture (DOM nodes and timers); holds no user data.",
  },
  {
    id: "shared/chrome/rowDeleteFocus.ts#mounted",
    reason:
      "Focus bookkeeping for the row-delete gesture (DOM nodes and timers); holds no user data.",
  },
  {
    id: "shared/chrome/rowDeleteFocus.ts#pin",
    reason:
      "Focus bookkeeping for the row-delete gesture (DOM nodes and timers); holds no user data.",
  },
  {
    id: "shared/chrome/rowDeleteFocus.ts#pinFrame",
    reason:
      "Focus bookkeeping for the row-delete gesture (DOM nodes and timers); holds no user data.",
  },
  {
    id: "shared/chrome/rowDeleteFocus.ts#timer",
    reason:
      "Focus bookkeeping for the row-delete gesture (DOM nodes and timers); holds no user data.",
  },
  {
    id: "shared/chrome/shortcuts.ts#TEXT_ENTRY_TAGS",
    reason: "Constant lookup table, never mutated after load; holds no user data.",
  },
  {
    id: "shared/chrome/useShortcut.ts#listenerAttached",
    reason: "Flag for the one document keydown listener; holds no user data.",
  },
  {
    id: "shared/chrome/useShortcut.ts#registry",
    reason:
      "Keyboard shortcut registrations owned by mounted components; holds handlers, not user data.",
  },
  {
    id: "shared/motion/useFirstMountForToken.ts#seen",
    reason:
      "Entrance-animation gate keyed by opaque scope and token strings; at worst it skips one animation.",
  },
  {
    id: "shared/session/sessionEpoch.ts#epoch",
    reason: "Monotonic id or epoch counter; holds no user data.",
  },
  {
    id: "shared/session/sessionReset.ts#declared",
    reason: "The coverage declarations themselves: file and identifier names, no user data.",
  },
  {
    id: "shared/session/sessionReset.ts#hooks",
    reason: "The registry itself: function pointers, no user data.",
  },
  {
    id: "shared/ui/Toast.tsx#toastLife",
    reason:
      "Display timers of mounted toasts; the toast data lives in the slice, which the root reducer resets.",
  },
  {
    id: "shared/ui/modalDialogRegistry.ts#listeners",
    reason:
      "Subscriber set kept across sign-out on purpose (design D3): a mounted consumer must still receive the next user's loads.",
  },
  {
    id: "shared/ui/modalDialogRegistry.ts#open",
    reason:
      "Open modal dialog elements owned by mounted components; holds DOM nodes, not user data.",
  },
  {
    id: "shared/ui/modalDialogRegistry.ts#top",
    reason: "The top open modal dialog element; holds a DOM node, not user data.",
  },
  {
    id: "shared/ui/panelFit.ts#safeAreaProbe",
    reason: "A hidden DOM element used to measure the safe area; holds no user data.",
  },
];
