// The one Redux-typed file of the resourceNames module (HEL-2041 D1): a name index over whatever workspace slices are
// loaded. Read only; it triggers no fetch, so a surface that renders before a slice loads simply gets the type phrase.
import { createSelector } from "@reduxjs/toolkit";

import { selectAllOutputs } from "../../features/pipelines/state/outputsSlice";
import type { RootState } from "../../store/store";
import { createNameIndex, type NameEntry, type NameIndex } from "./nameIndex";

const selectDashboards = (state: RootState) => state.dashboards.items;
const selectPipelines = (state: RootState) => state.pipelines.items;
const selectSources = (state: RootState) => state.sources.items;
const selectConnectors = (state: RootState) => state.connectors.items;

export const selectStoreNameIndex: (state: RootState) => NameIndex = createSelector(
  [selectDashboards, selectPipelines, selectSources, selectAllOutputs, selectConnectors],
  (dashboards, pipelines, sources, outputs, connectors) => {
    const entries: NameEntry[] = [
      ...dashboards.map((d) => ({ id: d.id, kind: "dashboard" as const, name: d.name })),
      ...pipelines.map((p) => ({ id: p.id, kind: "pipeline" as const, name: p.name })),
      ...sources.map((s) => ({ id: s.id, kind: "dataSource" as const, name: s.name })),
      ...outputs.map((o) => ({ id: o.id, kind: "output" as const, name: o.name })),
      ...connectors.map((c) => ({ id: c.id, kind: "connector" as const, name: c.name })),
    ];
    return createNameIndex(entries);
  },
);
