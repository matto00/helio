/**
 * Shared test helpers of the `insightSurface*.test.ts` files, split from `insightSurface.test.ts` (HEL-1945).
 */

import type { FakeFetch, McpHarness } from "../testing/mcpFetchHarness.js";

export interface Recorded {
  method: string;
  path: string;
  body: unknown;
}

export function recorder(responses: Record<string, { status: number; body: unknown }>) {
  const calls: Recorded[] = [];
  const fake: FakeFetch = (url, init) => {
    const parsed = new URL(url);
    const key = `${init.method} ${parsed.pathname}`;
    calls.push({
      method: String(init.method),
      path: parsed.pathname,
      body: init.body === undefined ? undefined : JSON.parse(String(init.body)),
    });
    const hit = responses[key];
    if (!hit) return { status: 500, body: { message: `unexpected ${key}` } };
    return hit;
  };
  return { fake, calls };
}

export async function listTools(h: McpHarness) {
  return (await h.client.listTools()).tools;
}
