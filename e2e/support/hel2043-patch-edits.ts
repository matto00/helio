// HEL-2043 -- the patch sets the follow-up e2e specs apply from the card: deletes (a dashboard, a pipeline, a data source)
// and a panel create plus delete. Each makes its own throwaway target through the API so the deleted thing is unrelated to
// the seeded board the spec opens.
import type { APIRequestContext } from "@playwright/test";

import { api } from "./hel1746-ask-ui";

export type EditMode =
  | "delete-dashboard"
  | "delete-pipeline"
  | "delete-source"
  | "panel-create-delete";

export interface EditExtras {
  /** The name of the dashboard, pipeline or data source the patch set deletes. */
  doomedName?: string;
  /** The panel the patch set creates, and the one it deletes. */
  createdTitle?: string;
  deletedTitle?: string;
}

interface Seeded {
  dashboardId: string;
  panelIds: string[];
}

async function staticSource(request: APIRequestContext, name: string): Promise<string> {
  const source = await api<{ id: string }>(
    request,
    "post",
    "/api/data-sources",
    { name, type: "static", columns: [{ name: "n", type: "integer" }], rows: [[1], [2]] },
    201,
  );
  return source.id;
}

export async function patchEdits(
  request: APIRequestContext,
  world: Seeded,
  mode: EditMode,
  label: string,
): Promise<{ input: unknown; extras: EditExtras }> {
  switch (mode) {
    case "delete-dashboard": {
      const doomedName = `Doomed board ${label}`;
      const made = await api<{ id: string }>(
        request,
        "post",
        "/api/dashboards",
        { name: doomedName },
        201,
      );
      return {
        input: {
          summary: "Delete a board",
          edits: [{ target: { kind: "dashboard", id: made.id }, op: "delete" }],
        },
        extras: { doomedName },
      };
    }
    case "delete-pipeline": {
      const doomedName = `Doomed pipeline ${label}`;
      const sourceId = await staticSource(request, `Doomed pipeline source ${label}`);
      const made = await api<{ id: string }>(
        request,
        "post",
        "/api/pipelines",
        { name: doomedName, roots: [{ sourceId }] },
        201,
      );
      return {
        input: {
          summary: "Delete a pipeline",
          edits: [{ target: { kind: "pipeline", id: made.id }, op: "delete" }],
        },
        extras: { doomedName },
      };
    }
    case "delete-source": {
      const doomedName = `Doomed source ${label}`;
      const id = await staticSource(request, doomedName);
      return {
        input: {
          summary: "Delete a source",
          edits: [{ target: { kind: "dataSource", id }, op: "delete" }],
        },
        extras: { doomedName },
      };
    }
    case "panel-create-delete": {
      const createdTitle = `Brand new ${label}`;
      return {
        input: {
          summary: "Replace a panel",
          edits: [
            {
              target: { kind: "panel" },
              op: "create",
              patch: { dashboardId: world.dashboardId, title: createdTitle, type: "text" },
            },
            { target: { kind: "panel", id: world.panelIds[1] }, op: "delete" },
          ],
        },
        extras: { createdTitle, deletedTitle: "Total" },
      };
    }
  }
}
