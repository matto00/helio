import { expect, type Page } from "@playwright/test";

import { selectRow } from "./pipelineSpine";
import { settleTransitions } from "./settleTransitions";

const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel1734", displayName: "HEL-1734", domain: "example.test" } as const;
export const DRAFT_TEXT = "Draft · unsaved changes";

export type Viewport = "desktop" | "phone";
export type Theme = "light" | "dark";

export async function post<T>(page: Page, url: string, data: unknown): Promise<T> {
  const res = await page.request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

interface Seeded {
  pipelineId: string;
  rootIds: string[];
  names: { a: string; b: string; c: string; d: string };
  sourceIds: { a: string; b: string; c: string; d: string };
}

/** Four static sources; a pipeline rooted on a and b with a filter step on a. c and d are free to add. */
export async function seed(page: Page): Promise<Seeded> {
  const rows = Array.from({ length: 14 }, (_, i) => [
    `2026-09-${String(i + 10).padStart(2, "0")}`,
    i % 5 === 0 ? "failed" : "success",
    260 + i * 7,
  ]);
  const make = async (letter: string) => {
    const name = `hel1734-src-${letter}`;
    const s = await post<{ id: string }>(page, "/api/data-sources", {
      name,
      type: "static",
      columns: [
        { name: "date", type: "string" },
        { name: "status", type: "string" },
        { name: "duration_s", type: "integer" },
      ],
      rows,
    });
    return { name, id: s.id };
  };
  const [a, b, c, d] = [await make("a"), await make("b"), await make("c"), await make("d")];
  const pipeline = await post<{ id: string; roots: { id: string }[] }>(page, "/api/pipelines", {
    name: "hel1734-pipe",
    roots: [{ sourceId: a.id }, { sourceId: b.id }],
  });
  await post(page, `/api/pipelines/${pipeline.id}/steps`, {
    type: "filter",
    rootId: pipeline.roots[0].id,
    config: {
      combinator: "and",
      conditions: [{ field: "duration_s", operator: ">=", value: "260" }],
    },
  });
  await post(page, `/api/pipelines/${pipeline.id}/run`, {});
  return {
    pipelineId: pipeline.id,
    rootIds: pipeline.roots.map((r) => r.id),
    names: { a: a.name, b: b.name, c: c.name, d: d.name },
    sourceIds: { a: a.id, b: b.id, c: c.id, d: d.id },
  };
}

/** Every /api request (any method) from now until `stop`. */
export function recordApi(page: Page): { stop: () => string[] } {
  const log: string[] = [];
  const onRequest = (r: { method(): string; url(): string }) => {
    const { pathname } = new URL(r.url());
    if (pathname.startsWith("/api/")) log.push(`${r.method()} ${pathname}`);
  };
  page.on("request", onRequest);
  return {
    stop: () => {
      page.off("request", onRequest);
      return log;
    },
  };
}

export const sourceCards = (page: Page) => page.locator(".spine-source-card");
export const draftCards = (page: Page) =>
  page.locator('.spine-source-card[data-draft-root="true"]');
const stepSheet = (page: Page) => page.getByRole("dialog", { name: "Step editor" });

export async function openPipeline(page: Page, pipelineId: string, theme: Theme): Promise<void> {
  await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
  await page.goto(`/pipelines/${pipelineId}`);
  await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
  await expect(page.getByRole("button", { name: /^Step 1: Filter rows, 14 rows/ })).toBeVisible();
  await expect(sourceCards(page)).toHaveCount(2);
  await page.evaluate(() => document.fonts.ready);
}

async function closeStepSheet(page: Page): Promise<void> {
  const s = stepSheet(page);
  if (await s.isVisible()) {
    await s.getByRole("button", { name: "Close" }).first().click();
    await expect(s).toBeHidden();
  }
}

/** Opens a draft by editing step 1's filter threshold. */
export async function openDraft(page: Page, viewport: Viewport): Promise<void> {
  if (viewport === "phone") {
    await page.getByRole("button", { name: /^Step 1:/ }).click();
    await expect(stepSheet(page)).toBeVisible();
    await settleTransitions(page);
    await stepSheet(page)
      .locator(".pipeline-detail-page__filter-condition-row input")
      .last()
      .fill("300");
    await closeStepSheet(page);
  } else {
    await selectRow(page, 0);
    await page.locator(".pipeline-detail-page__filter-condition-row input").last().fill("300");
  }
  await expect(page.getByText(DRAFT_TEXT).first()).toBeVisible();
}

/** "Add source" -> the modal -> pick `name` -> confirm. The button is enabled in a draft (HEL-1734). */
export async function addSource(page: Page, viewport: Viewport, name: string): Promise<void> {
  if (viewport === "desktop") {
    const button = page.getByRole("button", { name: "Add source", exact: true });
    await expect(button).toBeEnabled();
    await button.click();
  } else {
    await page.getByRole("button", { name: "Pipeline actions" }).click();
    const item = page.getByRole("menuitem", { name: "Add source" });
    await expect(item).toBeEnabled();
    await item.click();
  }
  const dialog = page.getByRole("dialog", { name: "Add a source" });
  await expect(dialog).toBeVisible();
  await dialog.getByRole("combobox", { name: "Data source" }).click();
  await page
    .getByRole("option", { name: new RegExp(name) })
    .first()
    .click();
  await dialog.getByRole("button", { name: "Add source", exact: true }).click();
  await expect(dialog).toBeHidden();
}

export async function removeSource(page: Page, name: string): Promise<void> {
  await page.getByRole("button", { name: `Source actions for ${name}` }).click();
  const item = page.getByRole("menuitem", { name: `Remove source ${name} from this pipeline` });
  await expect(item).toBeEnabled();
  await item.click();
}

export interface Body {
  roots?: { id?: string; clientId?: string; sourceId?: string }[];
  steps: { id?: string; clientId?: string }[];
  confirmCascade?: { rootIds?: string[] };
}

export async function saveAndRun(page: Page): Promise<Body> {
  const saved = page.waitForResponse(
    (r) => r.url().includes("/draft/save") && r.request().method() === "POST" && r.status() < 300,
  );
  await page.getByRole("button", { name: "Save and run" }).click();
  const response = await saved;
  return JSON.parse(response.request().postData() ?? "{}") as Body;
}

export async function storedRoots(page: Page, pipelineId: string): Promise<string[]> {
  const res = await page.request.get(`/api/pipelines/${pipelineId}`);
  const body = (await res.json()) as { roots: { dataSourceName: string }[] };
  return body.roots.map((r) => r.dataSourceName);
}

/** The forbidden writes while a draft is open: a root add or remove, or any request that names a client id. */
export function forbidden(log: string[]): string[] {
  return log.filter(
    (r) =>
      (!r.startsWith("GET ") && /\/roots(\/|$)/.test(r)) ||
      /draft-[0-9a-z]/.test(r.replace(/\/draft\/save|\/draft-preview/g, "")),
  );
}
