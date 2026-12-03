import {
  expect,
  type APIRequestContext,
  type Browser,
  type BrowserContext,
  type Locator,
  type Page,
} from "@playwright/test";

import { currentUserId, registerUser, type Credentials } from "./auth";

export const CSRF = { "X-Helio-Requested-With": "1" };
const DEV_PORT = process.env.DEV_PORT ?? "5173";
export const BASE_URL = `http://localhost:${DEV_PORT}`;
const RUN = Date.now();
export const TEXT_TITLE = `HEL1773 text panel ${RUN}`;
export const OUTPUT_TITLE = `HEL1773 output panel ${RUN}`;
export const SHARED_NAME = `HEL1773 shared board ${RUN}`;
export const OWN_NAME = `HEL1773 viewer own board ${RUN}`;
export const SWITCH_SHARED_NAME = `HEL1773 switch shared ${RUN}`;
export const SWITCH_OWN_NAME = `HEL1773 switch own ${RUN}`;
export const EDITOR_SOURCE = `HEL1773 editor source ${RUN}`;
const NOT_FOUND = "Dashboard not found";

export interface Actor {
  context: BrowserContext;
  page: Page;
  id: string;
  credentials: Credentials;
}

export async function newActor(browser: Browser, label: string): Promise<Actor> {
  const context = await browser.newContext({ baseURL: BASE_URL });
  const credentials = await registerUser(context.request, {
    prefix: "hel1773",
    label,
    displayName: "HEL1773",
  });
  const id = await currentUserId(context.request);
  // The register response set the session cookie on the context, so its pages are signed in already.
  const page = await context.newPage();
  return { context, page, id, credentials };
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

/** Records, from `watch()` on, every request to the Output and pipeline routes, every `/api` response that is an error,
 *  and every console error. `stop()` returns what was seen. */
export function watchNetwork(page: Page) {
  const outputRoutes: string[] = [];
  const badResponses: string[] = [];
  const consoleErrors: string[] = [];
  const onRequest = (request: { url(): string; method(): string }) => {
    const { pathname } = new URL(request.url());
    if (/^\/api\/(outputs|pipelines)(\/|$)/.test(pathname)) {
      outputRoutes.push(`${request.method()} ${pathname}`);
    }
  };
  const onResponse = (response: {
    url(): string;
    status(): number;
    request(): { method(): string };
  }) => {
    const { pathname } = new URL(response.url());
    if (pathname.startsWith("/api/") && response.status() >= 400) {
      badResponses.push(`${response.status()} ${response.request().method()} ${pathname}`);
    }
  };
  const onConsole = (message: { type(): string; text(): string }) => {
    if (message.type() === "error") consoleErrors.push(message.text());
  };
  page.on("request", onRequest);
  page.on("response", onResponse);
  page.on("console", onConsole);
  return {
    stop() {
      page.off("request", onRequest);
      page.off("response", onResponse);
      page.off("console", onConsole);
      return { outputRoutes, badResponses, consoleErrors };
    },
  };
}

export function expectInvariant(seen: ReturnType<ReturnType<typeof watchNetwork>["stop"]>): void {
  expect(seen.outputRoutes, "requests to /api/outputs or /api/pipelines").toEqual([]);
  expect(seen.badResponses, "/api responses that are errors").toEqual([]);
  expect(seen.consoleErrors, "console errors").toEqual([]);
}
export const panelTitle = (page: Page, title: string) =>
  page.locator("h3.panel-grid-card__title", { hasText: title });
export const notFoundOf = (page: Page) => page.getByText(NOT_FOUND);
export const tableCell = (scope: Page | Locator, text: string) =>
  scope.getByRole("cell", { name: text, exact: true });
export async function panelMenuItems(page: Page, title: string): Promise<string[]> {
  await page.getByRole("button", { name: `${title} panel actions` }).click();
  const items = await page.getByRole("menuitem").allInnerTexts();
  await page.keyboard.press("Escape");
  return items.map((t) => t.trim());
}
