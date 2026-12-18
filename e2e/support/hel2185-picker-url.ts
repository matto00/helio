// HEL-2185 -- shared helpers for the picker-url specs: three seeded dashboards (one markdown panel each, so a shown
// dashboard is recognisable by its body text), and the readings the scenarios assert on (URL, history, what is shown).

import { expect, type APIRequestContext, type Page } from "@playwright/test";

import { CSRF_HEADER } from "./auth";

export const AUTH = { prefix: "hel2185", displayName: "HEL-2185", isolate: true } as const;
export const NAMES = ["Pick A", "Pick B", "Pick C"] as const;
export type Name = (typeof NAMES)[number];

async function post<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.post(url, { data, headers: { [CSRF_HEADER]: "1" } });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

/** Dashboards in creation order (so the most recent is the last one: Pick C), each with a markdown note. */
export async function seedDashboards(
  request: APIRequestContext,
  names: readonly Name[] = NAMES,
): Promise<Record<Name, string>> {
  const ids = {} as Record<Name, string>;
  for (const name of names) {
    const dash = await post<{ id: string }>(request, "/api/dashboards", { name });
    const note = await post<{ id: string }>(request, "/api/panels", {
      dashboardId: dash.id,
      title: `${name} note`,
      type: "markdown",
      config: { content: `${name} body` },
    });
    await post(request, `/api/dashboards/${dash.id}/auto-layout`, {
      items: [{ panelId: note.id, w: 6, h: 4 }],
    });
    ids[name] = dash.id;
  }
  return ids;
}

export const path = (page: Page) => new URL(page.url()).pathname;

/** The note body of the dashboard on screen: the one place that says which dashboard is shown. */
export async function expectShown(page: Page, name: Name) {
  await expect(page.getByText(`${name} body`, { exact: true })).toBeVisible({ timeout: 15_000 });
  for (const other of NAMES.filter((n) => n !== name)) {
    await expect(page.getByText(`${other} body`, { exact: true })).toHaveCount(0);
  }
}

export const listRow = (page: Page, name: string) =>
  page.locator(".dashboard-list").getByRole("button", { name, exact: true });

export const sheetRow = (page: Page, name: string) =>
  page.getByRole("dialog").getByRole("button", { name: new RegExp(`^${name}`) });

export const chip = (page: Page, name: string) =>
  page.locator(".panel-list > .dashboard-chip-row").getByRole("button", { name });

export const historyLength = (page: Page) => page.evaluate(() => window.history.length);

export const tabNamed = (page: Page, name: string) =>
  page
    .getByRole("tablist", { name: "Open dashboards" })
    .getByRole("tab", { name: new RegExp(`^${name}(,|$)`) });
