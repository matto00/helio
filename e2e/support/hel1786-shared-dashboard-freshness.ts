import {
  expect,
  type APIRequestContext,
  type Browser,
  type BrowserContext,
  type Page,
} from "@playwright/test";

import { currentUserId, registerUser, type Credentials } from "./auth";

export const CSRF = { "X-Helio-Requested-With": "1" };
const DEV_PORT = process.env.DEV_PORT ?? "5173";
export const BASE_URL = `http://localhost:${DEV_PORT}`;
export const RUN = Date.now();
export const SOURCE_NAME = `HEL1786 Sales CSV ${RUN}`;
export const CHECKED_SOURCE_NAME = `HEL1786 Checked CSV ${RUN}`;
export const TABLE_TITLE = `HEL1786 table panel ${RUN}`;
export const CHECKED_TITLE = `HEL1786 checked panel ${RUN}`;
export const BOARD_NAME = `HEL1786 board ${RUN}`;

export interface Actor {
  context: BrowserContext;
  page: Page;
  id: string;
  credentials: Credentials;
}

export async function newActor(browser: Browser, label: string): Promise<Actor> {
  const context = await browser.newContext({ baseURL: BASE_URL });
  const credentials = await registerUser(context.request, {
    prefix: "hel1786",
    label,
    displayName: "HEL1786",
  });
  const id = await currentUserId(context.request);
  const page = await context.newPage();
  return { context, page, id, credentials };
}

export async function postJson<T>(
  request: APIRequestContext,
  url: string,
  data: unknown,
  status: number | number[],
): Promise<T> {
  const res = await request.post(url, { data, headers: CSRF });
  const ok = Array.isArray(status) ? status : [status];
  const text = await res.text();
  expect(ok, `${url}: ${res.status()} ${text}`).toContain(res.status());
  return (text ? JSON.parse(text) : {}) as T;
}

/** Every request to the Output and pipeline routes, every `/api` error response and every console error, from now on. */
export function watchNetwork(page: Page) {
  const outputRoutes: string[] = [];
  const badResponses: string[] = [];
  const consoleErrors: string[] = [];
  const statusReads: string[] = [];
  const onRequest = (request: { url(): string; method(): string }) => {
    const { pathname } = new URL(request.url());
    if (/^\/api\/(outputs|pipelines)(\/|$)/.test(pathname)) {
      outputRoutes.push(`${request.method()} ${pathname}`);
    }
    if (/^\/api\/dashboards\/[^/]+\/panel-status$/.test(pathname)) statusReads.push(pathname);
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
    peek: () => ({ outputRoutes, badResponses, consoleErrors, statusReads }),
    stop() {
      page.off("request", onRequest);
      page.off("response", onResponse);
      page.off("console", onConsole);
      return { outputRoutes, badResponses, consoleErrors, statusReads };
    },
  };
}

export function expectInvariant(seen: ReturnType<ReturnType<typeof watchNetwork>["stop"]>): void {
  expect(seen.outputRoutes, "requests to /api/outputs or /api/pipelines").toEqual([]);
  expect(seen.badResponses, "/api responses that are errors").toEqual([]);
  expect(seen.consoleErrors, "console errors").toEqual([]);
}
