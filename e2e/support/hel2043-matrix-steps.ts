// HEL-2043 (evaluation-5) -- the three `pipelineStep` rows of the refresh matrix. The step rows were left out in cycle 5 on the
// false ground that the pipeline page loads the pipeline each time it is opened: that holds for a page opened AFTER the change,
// not for a page that is already open (it keeps its own copy of the steps). Each row owns a pipeline with a filter step
// (`n >= 11`) and a limit step (`first 33`), the page text of which is what the checks look for.
import type { APIRequestContext } from "@playwright/test";

import { api } from "./hel1746-ask-ui";
import type { Row } from "./hel2043-matrix-rows";

const made = async (request: APIRequestContext, path: string, data: unknown) =>
  (await api<{ id: string }>(request, "post", path, data, 201)).id;

async function stepPipeline(request: APIRequestContext, label: string) {
  const sourceId = await made(request, "/api/data-sources", {
    name: `${label} src`,
    type: "static",
    columns: [{ name: "n", type: "integer" }],
    rows: [[1], [2]],
  });
  const id = await made(request, "/api/pipelines", { name: label, roots: [{ sourceId }] });
  const filter = await made(request, `/api/pipelines/${id}/steps`, {
    type: "filter",
    config: { combinator: "and", conditions: [{ field: "n", operator: ">=", value: "11" }] },
  });
  const limit = await made(request, `/api/pipelines/${id}/steps`, {
    type: "limit",
    config: { count: 33 },
  });
  return { id, filter, limit };
}

export const STEP_ROWS: Row[] = [
  {
    id: "step-update",
    prepare: async (request, _w, L) => {
      const p = await stepPipeline(request, `Step pipe ${L}`);
      return {
        edits: [
          {
            target: { kind: "pipelineStep", id: p.filter },
            op: "update",
            patch: {
              config: {
                combinator: "and",
                conditions: [{ field: "n", operator: ">=", value: "77" }],
              },
            },
          },
        ],
        screen: `/pipelines/${p.id}`,
        applied: { present: ["n ≥ 77"], absent: ["n ≥ 11"] },
        undone: { present: ["n ≥ 11"], absent: ["n ≥ 77"] },
      };
    },
  },
  {
    id: "step-create",
    prepare: async (request, _w, L) => {
      const p = await stepPipeline(request, `Step pipe ${L}`);
      return {
        edits: [
          {
            target: { kind: "pipelineStep", parentId: p.id },
            op: "create",
            patch: { type: "limit", config: { count: 5 } },
          },
        ],
        screen: `/pipelines/${p.id}`,
        applied: { present: ["first 5"] },
        undone: { absent: ["first 5"] },
      };
    },
  },
  {
    id: "step-delete",
    prepare: async (request, _w, L) => {
      const p = await stepPipeline(request, `Step pipe ${L}`);
      return {
        edits: [{ target: { kind: "pipelineStep", id: p.limit }, op: "delete" }],
        screen: `/pipelines/${p.id}`,
        applied: { absent: ["first 33"] },
        // The server does undo a step delete ("Undone."): the limit step is back, and stays after the refetch (cycle 7).
        undone: { present: ["first 33"] },
      };
    },
  },
];
