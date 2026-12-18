import {
  devices,
  type APIRequestContext,
  type Browser,
  type BrowserContext,
  type Page,
  type TestInfo,
} from "@playwright/test";
import { evidencePath } from "../support/evidencePath";

// HEL-450 device-plan support: Pixel 7 contexts, the status/measurement annotations the JSON report carries, and the
// console / network / layout-write watcher. Nothing here asserts; the plan files do.

export const TICKET = "HEL-450";
export const PORTRAIT = { width: 412, height: 915 } as const;
export const LANDSCAPE = { width: 915, height: 412 } as const;
export type Orientation = "portrait" | "landscape";
export type Theme = "light" | "dark";
export type Status = "EMULATED" | "OBSERVED" | "JUDGMENT" | "NEEDS-REAL-DEVICE";

/** The status goes into the JSON report as an annotation, so results.md derives its column from the runner's output. */
export function status(info: TestInfo, value: Status): void {
  info.annotations.push({ type: "status", description: value });
}

/** A named measurement (a JSON string) in the report; the one place a number is recorded rather than asserted. */
export function measurement(info: TestInfo, name: string, value: unknown): void {
  info.annotations.push({ type: `measurement:${name}`, description: JSON.stringify(value) });
}

export function size(o: Orientation): { width: number; height: number } {
  return o === "portrait" ? PORTRAIT : LANDSCAPE;
}

export interface PhoneOptions {
  storageState?: Awaited<ReturnType<APIRequestContext["storageState"]>>;
  orientation?: Orientation;
  /** The OS colour scheme (`prefers-color-scheme`). */
  colorScheme?: Theme;
  /** The in-app theme (`helio-theme`); defaults to the OS scheme. Pass null to leave it unset. */
  appTheme?: Theme | null;
}

/** A fresh Pixel 7 context (no service-worker state carried over) on `baseURL`. */
export async function phone(
  browser: Browser,
  baseURL: string,
  opts: PhoneOptions = {},
): Promise<{ context: BrowserContext; page: Page }> {
  const { orientation = "portrait", colorScheme = "light", storageState } = opts;
  const appTheme = opts.appTheme === undefined ? colorScheme : opts.appTheme;
  const context = await browser.newContext({
    ...devices["Pixel 7"],
    baseURL,
    viewport: size(orientation),
    colorScheme,
    serviceWorkers: "allow",
    storageState,
  });
  if (appTheme !== null) {
    await context.addInitScript((t) => window.localStorage.setItem("helio-theme", t), appTheme);
  }
  const page = await context.newPage();
  watch(page); // every page is watched; a test that fails early still reports its console and network (flushWatches)
  return { context, page };
}

export interface Watch {
  console: string[];
  pageErrors: string[];
  badResponses: string[];
  failedRequests: string[];
  /** Every non-GET request to a dashboard's own routes, tagged with the phase it was issued in. */
  layoutWrites: { phase: string; method: string; url: string }[];
  phase: string;
}

const watchers = new WeakMap<Page, Watch>();

// The backend allows 120 /api requests per user per 60 s (RATE_LIMIT_REQUESTS_PER_WINDOW). Every test here signs in as
// the same seeded user, and one dashboard load costs tens of requests, so back-to-back tests can 429 each other (the
// app then sits on "Still checking your session"). Pace the runner under the budget, and say so in results.md.
const apiStamps: number[] = [];
const WINDOW_MS = 60_000;
const PACE_LIMIT = 60;

/** Call from `test.beforeEach`: waits until fewer than PACE_LIMIT /api requests were issued in the last 60 s. */
export async function paceApiBudget(): Promise<void> {
  for (;;) {
    const cutoff = Date.now() - WINDOW_MS;
    while (apiStamps.length > 0 && apiStamps[0] < cutoff) apiStamps.shift();
    if (apiStamps.length < PACE_LIMIT) return;
    await new Promise((r) => setTimeout(r, 2000));
  }
}

/** Records console errors/warnings, page errors, 4xx/5xx and failed requests, and layout writes by phase. */
export function watch(page: Page): Watch {
  const existing = watchers.get(page);
  if (existing) return existing;
  const w: Watch = {
    console: [],
    pageErrors: [],
    badResponses: [],
    failedRequests: [],
    layoutWrites: [],
    phase: "start",
  };
  live.push(w);
  watchers.set(page, w);
  page.on("console", (m) => {
    if (m.type() === "error" || m.type() === "warning") {
      w.console.push(`${m.type()}: ${m.text()} @ ${m.location().url}`);
    }
  });
  page.on("pageerror", (e) => w.pageErrors.push(e.message));
  page.on("requestfailed", (r) =>
    w.failedRequests.push(`${r.method()} ${r.url()} ${r.failure()?.errorText}`),
  );
  page.on("response", (r) => {
    if (r.status() >= 400) w.badResponses.push(`${r.status()} ${r.request().method()} ${r.url()}`);
  });
  page.on("request", (r) => {
    if (r.url().includes("/api/")) apiStamps.push(Date.now());
    if (r.method() !== "GET" && /\/api\/dashboards\/[^/]+\//.test(r.url())) {
      w.layoutWrites.push({ phase: w.phase, method: r.method(), url: new URL(r.url()).pathname });
    }
  });
  return w;
}

/** Console errors that are not the expected anonymous `GET /api/auth/me` 401 of a signed-out load. */
export function unexpectedConsoleErrors(w: Watch): string[] {
  return w.console.filter(
    (line) => line.startsWith("error:") && !(line.includes("401") && line.includes("/api/auth/me")),
  );
}

/** Every watcher created by the running test (one worker runs the tests in order), so a FAILED test still reports. */
const live: Watch[] = [];
const flushed = new WeakSet<Watch>();

/** Call from `test.afterEach`: records the watchers of a test that failed before it reached its own attachWatch. */
export function flushWatches(info: TestInfo): void {
  for (const w of live.splice(0)) if (!flushed.has(w)) attachWatch(info, w);
}

export function attachWatch(info: TestInfo, w: Watch): void {
  if (flushed.has(w)) return;
  flushed.add(w);
  measurement(info, "console", w.console);
  measurement(info, "pageErrors", w.pageErrors);
  measurement(info, "badResponses", w.badResponses);
  measurement(info, "failedRequests", w.failedRequests);
}

/** A viewport screenshot written through `evidencePath`; returns the file name for the report. */
export async function shot(page: Page, info: TestInfo, file: string): Promise<string> {
  await page.screenshot({ path: evidencePath(TICKET, file) });
  info.annotations.push({ type: "screenshot", description: file });
  return file;
}

/** Switches the emulated orientation: the viewport swap a rotation produces (isMobile keeps touch and UA). */
export async function rotate(page: Page, to: Orientation): Promise<void> {
  await page.setViewportSize(size(to));
  await page.waitForTimeout(600);
}
