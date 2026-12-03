// HEL-1946: split by topic into ./state-surface-contrast-guard/*.ts (code moved verbatim, `export` added only where another
// module needs a name); this file stays the import surface with the original export list. The original header comment
// (HEL-866 design rationale) now opens ./state-surface-contrast-guard/constants.ts.
export {
  CSRF_HEADER,
  MAX_ELEMENTS_PER_VIEW,
  AUTH,
  THEMES,
  type Theme,
  DASH_NAME,
  SECOND_DASH_NAME,
  PIPELINE_NAME,
  SOURCE_NAME,
  sampleRefreshName,
  awaitSampleRefreshReady,
  CONNECTOR_NAME,
  type RouteKey,
  ROUTE_KEYS_HEAVIEST_FIRST,
  type Counts,
  CHROME_EXCLUDE,
} from "./state-surface-contrast-guard/constants";
export {
  type Backdrop,
  type Snapshot,
  readBackdrop,
  readSnapshot,
  describeElement,
  type ElementResult,
  type CandidateInfo,
  DOC_ID_ATTR,
} from "./state-surface-contrast-guard/backdrop";
export {
  stampDocument,
  assertPartitioned,
  collectCandidates,
} from "./state-surface-contrast-guard/partition";
export { probeView } from "./state-surface-contrast-guard/probe";
export { newCell, assertConnectorControlsCovered } from "./state-surface-contrast-guard/cell";
export { finishCell, expectRecentRecorded } from "./state-surface-contrast-guard/finish";
export { registerRouteCells } from "./state-surface-contrast-guard/routes";
