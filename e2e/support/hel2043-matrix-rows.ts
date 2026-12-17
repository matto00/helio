// HEL-2043 (cycle 5) -- one row per (target kind, op) a patch set can carry, each with the screen that shows the object and
// what that screen must show after the apply and after the undo, WITHOUT a reload. `undone: null` is a delete the server
// cannot undo ("structurally unrecoverable"): the "Applied." toast then offers no Undo (HEL-2176), and says why in plain words.
import type { APIRequestContext } from "@playwright/test";

import { api } from "./hel1746-ask-ui";

export interface Check {
  present?: string[];
  absent?: string[];
}
export interface Prepared {
  edits: unknown[];
  screen: string;
  applied: Check;
  undone: Check | null;
}
export interface WorldIds {
  dashboardId: string;
  panelIds: string[];
}
export interface Row {
  id: string;
  prepare: (request: APIRequestContext, world: WorldIds, label: string) => Promise<Prepared>;
}

const made = async (request: APIRequestContext, path: string, data: unknown) =>
  (await api<{ id: string }>(request, "post", path, data, 201)).id;
const source = (request: APIRequestContext, name: string) =>
  made(request, "/api/data-sources", {
    name,
    type: "static",
    columns: [{ name: "n", type: "integer" }],
    rows: [[1], [2]],
  });
const pipeline = async (request: APIRequestContext, name: string) =>
  made(request, "/api/pipelines", {
    name,
    roots: [{ sourceId: await source(request, `${name} src`) }],
  });
const target = (kind: string, id?: string) => ({ kind, ...(id ? { id } : {}) });

export const ROWS: Row[] = [
  {
    id: "dashboard-update",
    prepare: async (request, _w, L) => {
      const id = await made(request, "/api/dashboards", { name: `Board ${L}` });
      return {
        edits: [
          { target: target("dashboard", id), op: "update", patch: { name: `Board ${L} v2` } },
        ],
        screen: "/dashboards",
        applied: { present: [`Board ${L} v2`], absent: [`Board ${L}`] },
        undone: { present: [`Board ${L}`], absent: [`Board ${L} v2`] },
      };
    },
  },
  {
    id: "dashboard-create",
    prepare: async (_r, _w, L) => ({
      edits: [{ target: target("dashboard"), op: "create", patch: { name: `Fresh board ${L}` } }],
      screen: "/dashboards",
      applied: { present: [`Fresh board ${L}`] },
      undone: { absent: [`Fresh board ${L}`] },
    }),
  },
  {
    id: "dashboard-delete",
    prepare: async (request, _w, L) => {
      const id = await made(request, "/api/dashboards", { name: `Doomed board ${L}` });
      return {
        edits: [{ target: target("dashboard", id), op: "delete" }],
        screen: "/dashboards",
        applied: { absent: [`Doomed board ${L}`] },
        undone: null,
      };
    },
  },
  {
    id: "panel-update",
    prepare: async (_r, w, L) => ({
      edits: [
        { target: target("panel", w.panelIds[0]), op: "update", patch: { title: `Renamed ${L}` } },
      ],
      screen: `/dashboards/${w.dashboardId}`,
      applied: { present: [`Renamed ${L}`], absent: ["Orders"] },
      undone: { present: ["Orders"], absent: [`Renamed ${L}`] },
    }),
  },
  {
    id: "panel-create",
    prepare: async (_r, w, L) => ({
      edits: [
        {
          target: target("panel"),
          op: "create",
          patch: { dashboardId: w.dashboardId, title: `Brand new ${L}`, type: "text" },
        },
      ],
      screen: `/dashboards/${w.dashboardId}`,
      applied: { present: [`Brand new ${L}`] },
      undone: { absent: [`Brand new ${L}`] },
    }),
  },
  {
    id: "panel-delete",
    prepare: async (_r, w) => ({
      edits: [{ target: target("panel", w.panelIds[1]), op: "delete" }],
      screen: `/dashboards/${w.dashboardId}`,
      applied: { absent: ["Total"] },
      undone: { present: ["Total"] },
    }),
  },
  {
    id: "pipeline-update",
    prepare: async (request, _w, L) => {
      const id = await pipeline(request, `Pipe ${L}`);
      return {
        edits: [{ target: target("pipeline", id), op: "update", patch: { name: `Pipe ${L} v2` } }],
        screen: "/pipelines",
        applied: { present: [`Pipe ${L} v2`], absent: [`Pipe ${L}`] },
        undone: { present: [`Pipe ${L}`], absent: [`Pipe ${L} v2`] },
      };
    },
  },
  {
    id: "pipeline-create",
    prepare: async (request, _w, L) => {
      const sourceId = await source(request, `Fresh pipe ${L} src`);
      return {
        edits: [
          {
            target: target("pipeline"),
            op: "create",
            patch: { name: `Fresh pipe ${L}`, roots: [{ sourceId }] },
          },
        ],
        screen: "/pipelines",
        applied: { present: [`Fresh pipe ${L}`] },
        undone: { absent: [`Fresh pipe ${L}`] },
      };
    },
  },
  {
    id: "pipeline-delete",
    prepare: async (request, _w, L) => {
      const id = await pipeline(request, `Doomed pipe ${L}`);
      return {
        edits: [{ target: target("pipeline", id), op: "delete" }],
        screen: "/pipelines",
        applied: { absent: [`Doomed pipe ${L}`] },
        undone: null,
      };
    },
  },
  {
    id: "datasource-update",
    prepare: async (request, _w, L) => {
      const id = await source(request, `Src ${L}`);
      return {
        edits: [{ target: target("dataSource", id), op: "update", patch: { name: `Src ${L} v2` } }],
        screen: "/sources",
        applied: { present: [`Src ${L} v2`], absent: [`Src ${L}`] },
        undone: { present: [`Src ${L}`], absent: [`Src ${L} v2`] },
      };
    },
  },
  {
    id: "datasource-create",
    prepare: async (_r, _w, L) => ({
      edits: [
        {
          target: target("dataSource"),
          op: "create",
          patch: {
            name: `Fresh src ${L}`,
            type: "static",
            columns: [{ name: "n", type: "integer" }],
            rows: [[1]],
          },
        },
      ],
      screen: "/sources",
      applied: { present: [`Fresh src ${L}`] },
      undone: { absent: [`Fresh src ${L}`] },
    }),
  },
  {
    id: "datasource-delete",
    prepare: async (request, _w, L) => {
      const id = await source(request, `Doomed src ${L}`);
      return {
        edits: [{ target: target("dataSource", id), op: "delete" }],
        screen: "/sources",
        applied: { absent: [`Doomed src ${L}`] },
        undone: null,
      };
    },
  },
];

/** Rows whose objects live on the open pipeline page (steps and Outputs): that page loads the pipeline by id every time it
 *  is opened (`usePipelinePageLoad`), so the list rows above are the shared-store cases; these are driven on the page. */
export const PIPELINE_PAGE_ROWS: Row[] = [
  {
    id: "output-update",
    prepare: async (request, _w, L) => {
      const pid = await pipeline(request, `OutPipe ${L}`);
      const oid = await made(request, `/api/pipelines/${pid}/outputs`, {
        kind: "table",
        name: `Out ${L}`,
        config: {},
      });
      return {
        edits: [{ target: target("output", oid), op: "update", patch: { name: `Out ${L} v2` } }],
        screen: `/pipelines/${pid}`,
        applied: { present: [`Out ${L} v2`], absent: [`Out ${L}`] },
        // HEL-2176: undoing an Output update writes the previous name and config back.
        undone: { present: [`Out ${L}`], absent: [`Out ${L} v2`] },
      };
    },
  },
  {
    id: "output-create",
    prepare: async (request, _w, L) => {
      const pid = await pipeline(request, `OutPipe ${L}`);
      const nodeStepId = await made(request, `/api/pipelines/${pid}/steps`, {
        type: "filter",
        config: { combinator: "and", conditions: [{ field: "n", operator: ">=", value: "1" }] },
      });
      return {
        edits: [
          {
            target: { kind: "output", parentId: pid },
            op: "create",
            patch: { kind: "table", name: `New out ${L}`, nodeStepId, config: {} },
          },
        ],
        screen: `/pipelines/${pid}`,
        applied: { present: [`New out ${L}`] },
        undone: { absent: [`New out ${L}`] },
      };
    },
  },
  {
    id: "output-delete",
    prepare: async (request, _w, L) => {
      const pid = await pipeline(request, `OutPipe ${L}`);
      const oid = await made(request, `/api/pipelines/${pid}/outputs`, {
        kind: "table",
        name: `Gone out ${L}`,
        config: {},
      });
      return {
        edits: [{ target: target("output", oid), op: "delete" }],
        screen: `/pipelines/${pid}`,
        applied: { absent: [`Gone out ${L}`] },
        undone: null,
      };
    },
  },
];
