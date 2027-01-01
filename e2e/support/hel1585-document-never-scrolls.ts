import { expect, type Page } from "@playwright/test";

import { type Seeded } from "./hel1585Seed";

export const AUTH = { prefix: "hel1585", displayName: "HEL-1585", domain: "example.test" } as const;

/** Selectors that match a rendered error state (PageStatus's section error and EmptyState's error intent both carry
 *  role="alert"; the ErrorBoundary and the context list use plain text). Proven to match a real one by the third test. */
export const ERROR_STATE = [
  ".app-content [role='alert']",
  ".context-list [role='alert']",
  ".ui-empty-state--error",
  ".ui-page-status--section-error",
  ".app-content :text-matches('Something went wrong|Couldn.t load|Failed to load', 'i')",
].join(", ");

export interface RouteSpec {
  /** The AppRoutes pattern this entry covers. */
  pattern: string;
  /** A human label, also the step title. */
  label: string;
  /** The concrete path to visit. */
  path: (s: Seeded) => string;
  /** The sr-only heading's section label (every `AppShell` route has one). */
  heading: string | null;
}

export const ROUTES: RouteSpec[] = [
  { pattern: "/home", label: "home", path: () => "/home", heading: "Home" },
  { pattern: "/alerts", label: "alerts", path: () => "/alerts", heading: "Alerts" },
  { pattern: "/dashboards", label: "dashboards", path: () => "/dashboards", heading: "Dashboards" },
  {
    pattern: "/dashboards/:id",
    label: "dashboard detail",
    path: (s) => `/dashboards/${s.dashboardId}`,
    heading: "Dashboards",
  },
  { pattern: "/sources", label: "sources", path: () => "/sources", heading: "Data Sources" },
  {
    pattern: "/sources/:id",
    label: "source detail",
    path: (s) => `/sources/${s.sourceId}`,
    heading: "Data Sources",
  },
  {
    pattern: "/pipelines",
    label: "pipelines",
    path: () => "/pipelines",
    heading: "Data Pipelines",
  },
  {
    pattern: "/pipelines/:id",
    label: "pipeline detail (long steps)",
    path: (s) => `/pipelines/${s.longId}`,
    heading: "Data Pipelines",
  },
  {
    pattern: "/pipelines/:id",
    label: "pipeline detail (short steps)",
    path: (s) => `/pipelines/${s.shortId}`,
    heading: "Data Pipelines",
  },
  { pattern: "/connectors", label: "connectors", path: () => "/connectors", heading: "Connectors" },
  { pattern: "/chat", label: "chat", path: () => "/chat", heading: "Assistant" },
  { pattern: "/settings", label: "settings", path: () => "/settings", heading: "Settings" },
  { pattern: "/admin/usage", label: "admin usage", path: () => "/admin/usage", heading: "Usage" },
  {
    pattern: "/proposals/review",
    label: "proposal review",
    path: () => "/proposals/review",
    heading: "Review Proposal",
  },
  {
    pattern: "/patch-sets/review",
    label: "patch-set review",
    path: () => "/patch-sets/review",
    heading: "Review Changes",
  },
  {
    pattern: "/pipeline-proposals/review",
    label: "pipeline-proposal review",
    path: () => "/pipeline-proposals/review",
    heading: "Review Pipeline Proposal",
  },
  {
    pattern: "/combined-proposals/review",
    label: "combined-proposal review",
    path: () => "/combined-proposals/review",
    heading: "Review Combined Proposal",
  },
  // Outside AppShell (a minimal consent card) but behind ProtectedRoute; with no ?request= it renders its early return.
  { pattern: "/connect/mcp", label: "connect mcp", path: () => "/connect/mcp", heading: null },
];

export async function navigate(page: Page, path: string): Promise<void> {
  await page.evaluate((to) => {
    window.history.pushState({}, "", to);
    window.dispatchEvent(new PopStateEvent("popstate"));
  }, path);
  await expect(page).toHaveURL(new RegExp(`${path.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}$`));
}
