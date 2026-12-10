import { expect, type Locator, type Page } from "@playwright/test";

import { CSRF, THEMES } from "./hel1582Phone";

export const PAINT = [
  "backgroundColor",
  "borderTopColor",
  "borderLeftColor",
  "color",
  "outlineColor",
  "textDecorationLine",
  "filter",
  "transform",
  "boxShadow",
  "opacity",
] as const;
export type Paint = Record<(typeof PAINT)[number], string>;

export const paint = (loc: Locator): Promise<Paint> =>
  loc.evaluate((el, props) => {
    const cs = getComputedStyle(el);
    return Object.fromEntries(
      props.map((p) => [p, (cs as unknown as Record<string, string>)[p]]),
    ) as Paint;
  }, PAINT);

export async function noAnimations(page: Page) {
  await page.waitForFunction(() =>
    document.getAnimations().every((a) => a.playState !== "running"),
  );
}

export type Ctx = "P" | "T";

interface Seed {
  dashboardId: string;
  /** The first seeded dashboard (its tab is opened before the route's own, so it renders as an inactive tab). */
  otherDashboardId: string;
  sourceId: string;
}

interface Instance {
  name: string;
  ctx: Ctx;
  /** The stylesheet rule this instance covers (its own rule sets a visible paint). */
  rule: string;
  /** Not red on the unchanged CSS: measured and logged, never asserted. */
  probeOnly?: boolean;
  route: (seed: Seed) => string;
  control: (page: Page) => Locator;
  /** Not a touch instance: a tap on it changes state (activates the tab), so its post-tap paint is not a stuck hover. */
  desktopOnly?: boolean;
  /** Runs before the route is opened (e.g. to open a second dashboard tab). */
  prepare?: (page: Page, seed: Seed) => Promise<void>;
}

export const INSTANCES: Instance[] = [
  {
    name: "P1 home card",
    ctx: "P",
    rule: "features/home/ui/HomePage.css a.home-card:hover (border-color)",
    route: () => "/home",
    control: (page) => page.locator("a.home-card").first(),
  },
  {
    name: "P2 sources list row",
    ctx: "P",
    probeOnly: true,
    rule: "features/sources/ui/SourceListTable.css .source-list-table__row:hover (background)",
    route: () => "/sources",
    control: (page) => page.locator(".source-list-table__row").first(),
  },
  {
    name: "P3 settings add color",
    ctx: "P",
    probeOnly: true,
    rule: "features/settings/ui/PreferencesEditor.css .preferences-editor__add-btn:hover",
    route: () => "/settings",
    control: (page) => page.locator(".preferences-editor__add-btn").first(),
  },
  {
    name: "P4 command bar logo",
    ctx: "P",
    rule: "app/App.css .app-command-bar__logo:hover (background)",
    route: () => "/sources",
    control: (page) => page.locator(".app-command-bar__logo").first(),
  },
  {
    // An INACTIVE tab washes as a whole on hover; the ACTIVE tab has no hover wash (DashboardTabBar.css), so it is not a
    // hover instance. Opening the other dashboard first leaves its tab inactive beside the route's active one.
    name: "T1 inactive dashboard tab",
    ctx: "T",
    desktopOnly: true,
    rule: "features/dashboards/tabs/ui/DashboardTabBar.css .dashboard-tab:not(.dashboard-tab--active):hover",
    route: (s) => `/dashboards/${s.dashboardId}`,
    prepare: async (page, s) => {
      await page.goto(`/dashboards/${s.otherDashboardId}`);
      await expect(page.locator(".dashboard-tab--active")).toHaveCount(1);
    },
    // By name, not by "the inactive one": a tap activates its tab, and the control must stay the same tab after it.
    control: (page) => page.locator(".dashboard-tab", { hasText: /hel1735-.*-a$/ }),
  },
  {
    name: "T2 context-list selected dashboard row",
    ctx: "T",
    rule: "features/dashboards/ui/DashboardList.rows.css .dashboard-list__button:hover (background)",
    route: (s) => `/dashboards/${s.dashboardId}`,
    control: (page) => page.locator('.context-list .dashboard-list__button[aria-pressed="true"]'),
  },
  {
    name: "T3 rail item (Data Sources)",
    ctx: "T",
    rule: "app/shell/AppRail.css .app-rail__item:hover (background)",
    route: () => "/home",
    control: (page) => page.locator('a.app-rail__item[aria-label="Data Sources"]'),
  },
  {
    name: "T4 sources list row",
    ctx: "T",
    probeOnly: true,
    rule: "features/sources/ui/SourceListTable.css .source-list-table__row:hover (background)",
    route: () => "/sources",
    control: (page) => page.locator(".source-list-table__row").first(),
  },
  {
    name: "T5 rail logo",
    ctx: "T",
    rule: "app/shell/AppRail.css .app-rail__logo:hover (background)",
    route: () => "/sources",
    control: (page) => page.locator("a.app-rail__logo"),
  },
];

export async function seed(page: Page, label: string): Promise<Seed> {
  const post = async <T>(url: string, data: unknown): Promise<T> => {
    const res = await page.request.post(url, { data, headers: CSRF });
    expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
    return (await res.json()) as T;
  };
  const other = await post<{ id: string }>("/api/dashboards", { name: `hel1735-${label}-a` });
  const dash = await post<{ id: string }>("/api/dashboards", { name: `hel1735-${label}-b` });
  const source = await post<{ id: string }>("/api/data-sources", {
    name: `hel1735-${label}-src`,
    type: "static",
    columns: [{ name: "amount", type: "integer" }],
    rows: [[10], [20]],
  });
  return { dashboardId: dash.id, otherDashboardId: other.id, sourceId: source.id };
}

export async function open(page: Page, route: string, theme: (typeof THEMES)[number]) {
  await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
  await page.goto(route);
  await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
  await page.evaluate(() => document.fonts.ready);
}
