import { expect, type APIRequestContext, type Page } from "@playwright/test";

import { registerAndLogin } from "./auth";

const CSRF = { "X-Helio-Requested-With": "1" };
const ROWS = 12_345;

export async function seedBigPipeline(page: Page, request: APIRequestContext): Promise<string> {
  await registerAndLogin(page, request, {
    prefix: "hel1608cnt",
    displayName: "HEL-1608",
    domain: "example.test",
    label: "count",
    isolate: true,
  });
  const post = async <T>(url: string, data: unknown): Promise<T> => {
    const res = await page.request.post(url, { data, headers: CSRF });
    expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
    return (await res.json()) as T;
  };
  const csv =
    "n,label\n" + Array.from({ length: ROWS }, (_, i) => `${i},row-${i}`).join("\n") + "\n";
  const res = await page.request.post("/api/data-sources", {
    multipart: {
      name: "hel1608-big-src",
      file: { name: "big.csv", mimeType: "text/csv", buffer: Buffer.from(csv) },
    },
    headers: CSRF,
  });
  expect(res.status(), await res.text()).toBeLessThan(300);
  const source = (await res.json()) as { id: string };
  const pipeline = await post<{ id: string }>("/api/pipelines", {
    name: "hel1608-big-pipe",
    roots: [{ sourceId: source.id }],
  });
  const step = (type: string, config: unknown, extra: object = {}) =>
    post<{ id: string }>(`/api/pipelines/${pipeline.id}/steps`, { type, config, ...extra });
  await step("sort", { sortBy: [{ field: "label", direction: "asc" }] });
  const sort = await step("sort", { sortBy: [{ field: "n", direction: "desc" }] });
  await step(
    "sort",
    { sortBy: [{ field: "label", direction: "desc" }] },
    { parentStepId: sort.id, attachAsTail: true },
  );
  // A trunk step whose title ("Compute column") is truncated at compact widths: the selected-row menu must not
  // cover a title that fills line one.
  await step("compute", { column: "m", expression: "n / 60", type: "float" });
  // An Output card too (HEL-1671: its menu follows the same rule).
  await post(`/api/pipelines/${pipeline.id}/outputs`, {
    kind: "table",
    name: "hel1608_out",
    config: {},
    nodeStepId: sort.id,
  });
  await post(`/api/pipelines/${pipeline.id}/run`, {});
  return pipeline.id;
}

export async function openPipeline(page: Page, pipelineId: string): Promise<void> {
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto(`/pipelines/${pipelineId}`);
  await expect(page.locator(".spine-row__count", { hasText: "12,345" }).first()).toBeVisible({
    timeout: 60_000,
  });
  await page.evaluate(() => document.fonts.ready);
}

export async function setListWidth(page: Page, listWidth: "default" | "max"): Promise<void> {
  if (listWidth === "max") {
    await page.getByRole("separator").first().focus();
    await page.keyboard.press("End");
  }
}

/** Parks the pointer away from the spine and drops focus, so only the state under test reveals anything. */
export async function settle(page: Page, width: number): Promise<void> {
  await page.setViewportSize({ width, height: 900 });
  await page.mouse.move(0, 0);
  await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
  await page.waitForTimeout(350);
}

/** The spine column's own content box, which is what the compact container query measures (compact iff <= 226). */
export async function spineMode(page: Page): Promise<{ box: number; compact: boolean }> {
  return page.evaluate(() => {
    const sp = document.querySelector<HTMLElement>(".spine-body__spine")!;
    const cs = getComputedStyle(sp);
    const box = sp.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);
    return { box, compact: box <= 226 };
  });
}
