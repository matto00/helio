import { expect, type APIRequestContext, type Locator, type Page } from "@playwright/test";

import type { EchartsInstance, ReactFiber } from "./echartsFiber";

export const CSRF = { "X-Helio-Requested-With": "1" };
export const STORED_BG = "#112233";
export const STORED_COLOR = "#aabbcc";
export const STORED_TRANSPARENCY = 0.555;

interface ApiPanel {
  id: string;
  title: string;
  appearance: {
    background: string;
    color: string;
    transparency: number;
    chart?: { chartType?: string };
  };
}

export async function postJson<T>(
  request: APIRequestContext,
  url: string,
  data: unknown,
  status: number,
): Promise<T> {
  const res = await request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url}: ${await res.text()}`).toBe(status);
  return (await res.json()) as T;
}

export async function serverPanel(
  request: APIRequestContext,
  dashboardId: string,
  panelId: string,
): Promise<ApiPanel> {
  const res = await request.get(`/api/dashboards/${dashboardId}/panels`);
  expect(res.status()).toBe(200);
  const body = (await res.json()) as { items?: ApiPanel[] } | ApiPanel[];
  const items = Array.isArray(body) ? body : (body.items ?? []);
  const found = items.find((p) => p.id === panelId);
  expect(found, `panel ${panelId} on the server`).toBeTruthy();
  return found!;
}

/** The rendered `series[].type` list of the first chart inside `card` (null until reachable). */
async function seriesTypes(card: Locator): Promise<string[] | null> {
  return card
    .locator("canvas")
    .first()
    .evaluate((canvas) => {
      let host: Element | null = canvas;
      type Comp = { getEchartsInstance(): EchartsInstance };
      let comp: Comp | null = null;
      while (host && !comp) {
        const key = Object.keys(host).find((k) => k.startsWith("__reactFiber$"));
        let f: ReactFiber | null | undefined = key
          ? (host as unknown as Record<string, ReactFiber>)[key]
          : null;
        while (f) {
          if (f.stateNode && typeof f.stateNode.getEchartsInstance === "function") {
            comp = f.stateNode as Comp;
            break;
          }
          f = f.return;
        }
        host = host.parentElement;
      }
      if (!comp) return null;
      const o = comp.getEchartsInstance().getOption();
      return ((o.series ?? []) as { type?: string }[]).map((s) => s.type ?? "");
    })
    .catch(() => null);
}

export async function renderedType(card: Locator): Promise<string> {
  await expect(card.locator("canvas").first()).toBeVisible({ timeout: 15_000 });
  let seen: string[] | null = null;
  await expect
    .poll(
      async () => {
        seen = await seriesTypes(card);
        return seen !== null && seen.length > 0;
      },
      { timeout: 15_000 },
    )
    .toBe(true);
  return Array.from(new Set(seen!)).join(",");
}

interface ClientState {
  appearance: ApiPanel["appearance"] | undefined;
  title: string | undefined;
  pending: unknown;
}

/** The panel's Redux state, read through the react-redux Provider's store (found by walking the fiber tree). */
export async function clientState(page: Page, panelId: string): Promise<ClientState> {
  return page.evaluate((id) => {
    type Fiber = {
      child?: Fiber | null;
      sibling?: Fiber | null;
      memoizedProps?: { store?: { getState(): unknown } } | null;
    };
    const root = document.getElementById("root") as unknown as Record<string, Fiber> | null;
    const key = root ? Object.keys(root).find((k) => k.startsWith("__reactContainer$")) : undefined;
    let store: { getState(): unknown } | undefined;
    const stack: Fiber[] = key && root ? [root[key]] : [];
    while (stack.length && !store) {
      const f = stack.pop()!;
      if (f.memoizedProps && typeof f.memoizedProps.store?.getState === "function") {
        store = f.memoizedProps.store;
        break;
      }
      if (f.sibling) stack.push(f.sibling);
      if (f.child) stack.push(f.child);
    }
    if (!store) throw new Error("redux store not found");
    const panels = (
      store.getState() as {
        panels: {
          items: { id: string; title: string; appearance: unknown }[];
          pendingPanelUpdates: Record<string, unknown>;
        };
      }
    ).panels;
    const p = panels.items.find((x) => x.id === id);
    return {
      appearance: JSON.parse(JSON.stringify(p?.appearance ?? null)) ?? undefined,
      title: p?.title,
      pending: JSON.parse(JSON.stringify(panels.pendingPanelUpdates[id] ?? null)),
    } as ClientState;
  }, panelId);
}

export async function openEdit(page: Page, title: string): Promise<Locator> {
  const card = page.locator(".react-grid-item", { hasText: title });
  await expect(card).toBeVisible({ timeout: 15_000 });
  await card.getByRole("button", { name: `${title} panel actions` }).click();
  await page.getByRole("menuitem", { name: "Customize" }).click();
  const sheet = page.getByRole("dialog", { name: /HEL-1615 .* settings$/ });
  await expect(sheet).toBeVisible();
  await expect(sheet.getByLabel("Panel title")).toBeVisible();
  return sheet;
}
