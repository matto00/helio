/**
 * HEL-1911 -- a 2xx answer whose body read breaks (reset, or closed before the declared length) is a
 * typed `HelioBodyReadError`, never a raw undici `TypeError: terminated`.
 *
 * The reset and early-close cases run against a real `node:http` server on 127.0.0.1 and the real global
 * `fetch`, so the cause text is what undici really produces. The userinfo cases use a fake body whose
 * failure text embeds the request URL.
 */
import http from "node:http";
import type { AddressInfo } from "node:net";
import type { Socket } from "node:net";
import {
  HelioApiError,
  HelioBodyReadError,
  HelioHttpClient,
  HelioTimeoutError,
  runWithRateLimitScope,
  type HelioRequestInit,
} from "./httpClient.js";
import type { HelioConfig } from "./config.js";

const CANCELLED = "tool invocation cancelled while waiting for the Helio backend";
const flush = (ms = 0) => new Promise((resolve) => setTimeout(resolve, ms));

type Behaviour = (res: http.ServerResponse) => void;

let server: http.Server;
let sockets: Set<Socket>;
let behaviour: Behaviour;
let origin: string;

beforeEach(async () => {
  sockets = new Set();
  server = http.createServer((_req, res) => behaviour(res));
  server.on("connection", (s) => {
    sockets.add(s);
    s.on("close", () => sockets.delete(s));
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  origin = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
});

afterEach(async () => {
  for (const s of sockets) s.destroy();
  await new Promise<void>((resolve) => server.close(() => resolve()));
});

function partialHead(res: http.ServerResponse): void {
  res.writeHead(200, { "content-type": "application/json", "content-length": "1000" });
  res.write('{"partial":');
}

function realClient(
  baseUrl: string,
  fetchImpl: (url: string, init: HelioRequestInit) => Promise<Response>,
  requestTimeoutSeconds?: number,
) {
  const fetchSpy = jest.fn(fetchImpl);
  const config: HelioConfig = { baseUrl, pat: "pat-abc", requestTimeoutSeconds };
  const client = new HelioHttpClient(config, {
    fetchImpl: fetchSpy,
    sleep: () => Promise.resolve(),
    warn: () => {},
  });
  return { client, fetchSpy };
}

const realFetch = (url: string, init: HelioRequestInit) => fetch(url, init);

describe("a 2xx body read that breaks mid-stream", () => {
  const cases: [string, Behaviour][] = [
    [
      "resets the connection mid-body",
      (res) => {
        partialHead(res);
        setTimeout(() => res.socket?.resetAndDestroy(), 20);
      },
    ],
    [
      "closes the connection before the declared length",
      (res) => {
        partialHead(res);
        setTimeout(() => res.socket?.end(), 20);
      },
    ],
  ];

  it.each(cases)("the backend %s -> HelioBodyReadError", async (_name, behave) => {
    behaviour = behave;
    const { client, fetchSpy } = realClient(origin, realFetch);
    const err = await client.get("/api/dashboards").catch((e: unknown) => e);
    expect(err).toBeInstanceOf(HelioBodyReadError);
    expect(err).toBeInstanceOf(HelioApiError);
    const typed = err as HelioBodyReadError;
    expect(typed.name).toBe("HelioBodyReadError");
    expect(typed.status).toBe(200);
    expect(typed.url).toBe(`${origin}/api/dashboards`);
    expect(typed.message).toContain("GET");
    expect(typed.message).toContain("/api/dashboards");
    expect(typed.message).not.toContain("127.0.0.1");
    expect(typed.message).not.toContain("://");
    expect(fetchSpy).toHaveBeenCalledTimes(1);
  });
});

describe("userinfo of the base URL never leaks from a broken body read", () => {
  const FIXTURES = [
    { name: "plain", base: "https://ops:s3cretPW@h.test:8443/helio" },
    { name: "normalized", base: "https://ops:p@ss|w;rd@H.Test:8443/helio" },
  ];
  const FORBIDDEN = ["s3cretPW", "p@ss|w;rd", "ss|w;rd", "p%40ss%7Cw%3Brd", "ops:"];
  const expectNoLeak = (text: string) => {
    for (const needle of FORBIDDEN) expect(text).not.toContain(needle);
  };

  it.each(FIXTURES)(
    "a body failure whose text embeds the URL ($name) is masked in url and message",
    async ({ base }) => {
      const fake = (url: string) =>
        Promise.resolve({
          status: 200,
          statusText: "OK",
          ok: true,
          headers: { get: () => "application/json" },
          text: () =>
            Promise.reject(new TypeError(`terminated while reading ${url} (userinfo present)`)),
        } as unknown as Response);
      const { client } = realClient(base, fake);
      const err = (await client.get("/api/x").catch((e: unknown) => e)) as HelioApiError;
      expect(err).toBeInstanceOf(HelioBodyReadError);
      expect(err.message).toContain("https://***@h.test:8443/helio/api/x");
      expectNoLeak(`${err.url}\n${err.message}\n${String(err)}`);
    },
  );

  it("a real reset through a fetch wrapper that strips the userinfo masks the url", async () => {
    behaviour = (res) => {
      partialHead(res);
      setTimeout(() => res.socket?.resetAndDestroy(), 20);
    };
    const stripping = (url: string, init: HelioRequestInit) => {
      const parsed = new URL(url);
      parsed.username = "";
      parsed.password = "";
      return fetch(parsed.toString(), init);
    };
    const withUserinfo = origin.replace("http://", "http://ops:s3cretPW@");
    const { client } = realClient(withUserinfo, stripping);
    const err = (await client.get("/api/x").catch((e: unknown) => e)) as HelioApiError;
    expect(err).toBeInstanceOf(HelioBodyReadError);
    expect(err.url).toBe(`http://***@${origin.replace("http://", "")}/api/x`);
    expectNoLeak(`${err.url}\n${err.message}`);
  });
});

describe("our own abort keeps its error while the 2xx body is being read", () => {
  const stall: Behaviour = (res) => {
    partialHead(res); // headers + a partial chunk, then silence
  };

  it("own timeout -> HelioTimeoutError, not HelioBodyReadError", async () => {
    behaviour = stall;
    const { client } = realClient(origin, realFetch, 0.3);
    const err = await client.get("/api/x").catch((e: unknown) => e);
    expect(err).toBeInstanceOf(HelioTimeoutError);
    expect(err).not.toBeInstanceOf(HelioBodyReadError);
    expect((err as HelioApiError).status).toBe(0);
  });

  it("own cancel -> the cancellation error, not HelioBodyReadError", async () => {
    behaviour = stall;
    const { client } = realClient(origin, realFetch, 30);
    const controller = new AbortController();
    const pending = runWithRateLimitScope(controller.signal, () =>
      client.get("/api/x").catch((e: unknown) => e),
    );
    await flush(150); // headers and the partial chunk have arrived; the body read is stalled
    controller.abort();
    const err = await pending;
    expect(err).toBeInstanceOf(HelioApiError);
    expect(err).not.toBeInstanceOf(HelioBodyReadError);
    expect((err as HelioApiError).status).toBe(0);
    expect((err as HelioApiError).message).toBe(CANCELLED);
  });
});
