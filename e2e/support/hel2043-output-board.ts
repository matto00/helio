// HEL-2043 (skeptic-final-2, CR1): an assistant patch set that updates an Output's config, applied while a dashboard that shows
// that Output is open. The chart panel's annotation is the visible text the checks look for.
import { expect, type APIRequestContext, type Locator, type Page } from "@playwright/test";

import { api } from "./hel1746-ask-ui";
import type { WorldIds } from "./hel2043-matrix-rows";

type Json = Record<string, unknown>;
const CONFIG: Json = {
  fieldMapping: { xAxis: "region", yAxis: "amount" },
  chartType: "bar",
  annotation: "Old note",
};

export interface OutputBoard {
  boardId: string;
  outputId: string;
  pipelineId: string;
  edits: unknown[];
  /** The names the provenance popover shows before the apply (pipeline, first source). */
  pipelineName: string;
  sourceName: string;
}

export type BoardEdit = "config" | "pipelineName" | "sourceName";

/** A chart Output (annotation "Old note") on its own panel "Sales" of the seeded dashboard, and the patch set that changes it. */
export async function prepareOutputBoard(
  request: APIRequestContext,
  world: WorldIds,
  board: { current: OutputBoard | null },
  edit: BoardEdit = "config",
): Promise<unknown[]> {
  const outs = (await (await request.get("/api/outputs")).json()).items as { pipelineId: string }[];
  const pipelineId = outs[0].pipelineId;
  const made = await api<{ id: string }>(
    request,
    "post",
    `/api/pipelines/${pipelineId}/outputs`,
    { kind: "chart", name: "Sales chart", config: CONFIG },
    201,
  );
  await api(request, "post", `/api/pipelines/${pipelineId}/run`, {}, 200);
  await api(
    request,
    "post",
    "/api/panels",
    {
      dashboardId: world.dashboardId,
      title: "Sales",
      type: "output",
      config: { outputId: made.id },
    },
    201,
  );
  const pipelineName = (
    (await (await request.get(`/api/pipelines/${pipelineId}`)).json()) as { name: string }
  ).name;
  const sources = (await (await request.get("/api/data-sources")).json()) as
    | { items?: { id: string; name: string }[] }
    | { id: string; name: string }[];
  const source = (Array.isArray(sources) ? sources : (sources.items ?? []))[0];
  const edits =
    edit === "config"
      ? [
          {
            target: { kind: "output", id: made.id },
            op: "update",
            patch: { config: { ...CONFIG, chartType: "pie", annotation: "New note" } },
          },
        ]
      : edit === "pipelineName"
        ? [
            {
              target: { kind: "pipeline", id: pipelineId },
              op: "update",
              patch: { name: `${pipelineName} renamed` },
            },
          ]
        : [
            {
              target: { kind: "dataSource", id: source.id },
              op: "update",
              patch: { name: `${source.name} renamed` },
            },
          ];
  board.current = {
    boardId: world.dashboardId,
    outputId: made.id,
    pipelineId,
    edits,
    pipelineName,
    sourceName: source.name,
  };
  return edits;
}

/** The "Sales" panel card on the open dashboard. */
export const salesPanel = (page: Page): Locator =>
  page.locator(".react-grid-item").filter({ hasText: "Sales" }).first();

export async function showsNote(page: Page, note: "Old note" | "New note", timeout = 15_000) {
  const other = note === "Old note" ? "New note" : "Old note";
  await expect(salesPanel(page)).toContainText(note, { timeout });
  await expect(salesPanel(page)).not.toContainText(other);
}

/** A full page load of the dashboard, then the note the panel must show (the warm copy and the cache are in play). */
export async function reloadShows(page: Page, note: "Old note" | "New note") {
  await page.reload();
  await showsNote(page, note, 30_000);
}
