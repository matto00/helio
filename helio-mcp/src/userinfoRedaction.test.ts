/**
 * HEL-1904 -- no username or password of HELIO_API_BASE_URL reaches an error message, `err.url`, the 429
 * warn line or a tool result. Two fixtures: a plain one, and one whose password the URL serializer
 * re-encodes (raw `p@ss|w;rd`, serialized `p%40ss%7Cw%3Brd`), so each display site must mask the form it
 * actually prints.
 */
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { createServer } from "./server.js";
import { HelioApi } from "./helioApi.js";
import { HelioApiError, HelioAuthError, HelioHttpClient } from "./httpClient.js";
import type { HelioConfig } from "./config.js";

const FIXTURES = [
  { name: "plain", base: "https://ops:s3cretPW@h.test:8443/helio" },
  { name: "normalized", base: "https://ops:p@ss|w;rd@H.Test:8443/helio" },
] as const;
const MASKED_BASE = "https://***@h.test:8443/helio";
const FORBIDDEN = ["s3cretPW", "p@ss|w;rd", "ss|w;rd", "p%40ss%7Cw%3Brd", "ops:"];

function expectNoLeak(text: string): void {
  for (const needle of FORBIDDEN) expect(text).not.toContain(needle);
}

function clientFor(base: string, fetchImpl: (url: string) => Promise<Response>) {
  const warnings: string[] = [];
  const config = { baseUrl: base, pat: "pat-abc" } as HelioConfig;
  const client = new HelioHttpClient(config, {
    fetchImpl: fetchImpl as never,
    sleep: () => Promise.resolve(),
    warn: (m) => {
      warnings.push(m);
    },
  });
  return { client, warnings };
}

/** What a real fetch does with a userinfo URL: throw a TypeError embedding the URL it received. */
const refusing = (url: string): Promise<Response> =>
  Promise.reject(
    new TypeError(`Request cannot be constructed from a URL that includes userinfo: ${url}`),
  );

function throttled(): Response {
  return {
    status: 429,
    statusText: "429",
    ok: false,
    headers: { get: (name: string) => (name.toLowerCase() === "retry-after" ? "1" : null) },
    json: async () => ({ message: "slow down" }),
    text: async () => JSON.stringify({ message: "slow down" }),
  } as unknown as Response;
}

describe.each(FIXTURES)("userinfo redaction ($name fixture)", ({ base }) => {
  it("HelioApiError masks the url and scrubs userinfo text out of the message", () => {
    const received = new URL(`${base}/api/x`).toString();
    const err = new HelioApiError(0, received, `failed at ${received} twice: ${received}`);
    expect(err.url).toBe("https://***@h.test:8443/helio/api/x");
    expect(err.message).toBe(
      "failed at https://***@h.test:8443/helio/api/x twice: https://***@h.test:8443/helio/api/x",
    );
    expectNoLeak(`${err.url}\n${err.message}\n${String(err)}`);
  });

  it("HelioAuthError (a subclass) masks too", () => {
    const err = new HelioAuthError(new URL(`${base}/api/x`).toString());
    expectNoLeak(`${err.url}\n${err.message}`);
  });

  it("a network failure names the masked base and leaks nothing", async () => {
    const { client } = clientFor(base, refusing);
    const err = (await client.get("/api/x").catch((e: unknown) => e)) as HelioApiError;
    expect(err).toBeInstanceOf(HelioApiError);
    expect(err.message).toBe(
      `Could not reach the Helio API at ${MASKED_BASE}. Check HELIO_API_BASE_URL and your network connection; ` +
        `for a local backend, check that it is running. ` +
        `(Request cannot be constructed from a URL that includes userinfo: ${MASKED_BASE}/api/x)`,
    );
    expect(err.url).toBe(`${MASKED_BASE}/api/x`);
    expectNoLeak(`${err.url}\n${err.message}\n${String(err)}`);
  });

  it("the 429 retry warn line and the final error leak nothing", async () => {
    const { client, warnings } = clientFor(base, () => Promise.resolve(throttled()));
    const err = (await client.get("/api/x").catch((e: unknown) => e)) as HelioApiError;
    expect(warnings.length).toBeGreaterThan(0);
    expect(warnings[0]).toContain(`GET ${MASKED_BASE}/api/x;`);
    expectNoLeak(warnings.join("\n"));
    expectNoLeak(`${err.url}\n${err.message}`);
  });

  it("a tool result for a failed request leaks nothing", async () => {
    const { client } = clientFor(base, refusing);
    const server = createServer(new HelioApi(client));
    const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
    const mcp = new Client({ name: "test-client", version: "0.0.0" });
    await Promise.all([server.connect(serverTransport), mcp.connect(clientTransport)]);
    const result = (await mcp.callTool({ name: "list_dashboards", arguments: {} })) as {
      isError?: boolean;
      content: { text: string }[];
    };
    expect(result.isError).toBe(true);
    const text = result.content.map((c) => c.text).join("\n");
    expect(text).toContain(MASKED_BASE);
    expectNoLeak(text);
  });
});
