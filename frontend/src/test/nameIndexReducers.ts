// HEL-2042: the proposal review pages read `selectStoreNameIndex` (dashboards, pipelines, sources, Outputs, connectors),
// so a test store that renders one of them carries these slices. Spread first, then add the file's own reducers.
import { connectorsReducer } from "../features/connectors/state/connectorsSlice";
import { dashboardsReducer } from "../features/dashboards/state/dashboardsSlice";
import { outputsReducer } from "../features/pipelines/state/outputsSlice";
import { pipelinesReducer } from "../features/pipelines/state/pipelinesSlice";
import { sourcesReducer } from "../features/sources/state/sourcesSlice";

export const nameIndexReducers = {
  dashboards: dashboardsReducer,
  pipelines: pipelinesReducer,
  sources: sourcesReducer,
  outputs: outputsReducer,
  connectors: connectorsReducer,
};
