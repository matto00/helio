/**
 * Shared test helpers of the `httpClient*.test.ts` files, split from `httpClient.test.ts` (HEL-1945).
 */

import { HelioHttpClient, type HelioRequestInit } from "../httpClient.js";
import type { HelioConfig } from "../config.js";

export const config: HelioConfig = { baseUrl: "https://helio.test", pat: "pat-abc" } as HelioConfig;

/** A `Response`-shaped stub — only the fields `dispatch` actually reads. */
export function reply(status: number, body: unknown, headers: Record<string, string> = {}) {
  return {
    status,
    statusText: String(status),
    ok: status >= 200 && status < 300,
    headers: { get: (name: string) => headers[name.toLowerCase()] ?? null },
    json: async () => body,
    text: async () => (body === undefined ? "" : JSON.stringify(body)),
  } as unknown as Response;
}

/** Queues responses; records every sleep the client asks for. */
export function harness(responses: Response[]) {
  const slept: number[] = [];
  const calls: { url: string; init: HelioRequestInit }[] = [];
  const fetchImpl = (url: string, init: HelioRequestInit) => {
    calls.push({ url, init });
    const next = responses.shift();
    if (!next) throw new Error("fetch called more times than the test queued");
    return Promise.resolve(next);
  };
  const sleep = (ms: number) => {
    slept.push(ms);
    return Promise.resolve();
  };
  const warnings: string[] = [];
  const warn = (message: string) => {
    warnings.push(message);
  };
  const client = new HelioHttpClient(config, { fetchImpl, sleep, warn });
  return { client, slept, calls, warnings };
}
