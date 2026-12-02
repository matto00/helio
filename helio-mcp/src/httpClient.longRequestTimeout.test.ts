/**
 * HEL-1912 -- the synchronous pipeline run and the CSV content upload get a 120 s floor
 * (max of the configured timeout and 120 s); every other call keeps the configured timeout.
 * HEL-1927 -- the two proposal-apply calls that run a pipeline synchronously
 * (applyPipelineProposal, applyCombinedProposal) join the floor list; the dashboard-only
 * applyProposal stays on the default.
 *
 * Requests go to a real `node:http` server on 127.0.0.1 that accepts and never answers, through the
 * real global `fetch`. The timer is injected: it records the duration asked for and fires only when
 * a test says so, so nothing waits in real time.
 */
import http from "node:http";
import type { AddressInfo, Socket } from "node:net";
import { HelioApi } from "./helioApi.js";
import { HelioHttpClient, HelioTimeoutError, type HelioRequestInit } from "./httpClient.js";
import type { HelioConfig } from "./config.js";

interface FakeTimer {
  ms: number;
  cleared: boolean;
  fire: () => void;
}

let server: http.Server;
let sockets: Set<Socket>;
let origin: string;
let timers: FakeTimer[];

beforeEach(async () => {
  sockets = new Set();
  timers = [];
  server = http.createServer(() => {
    /* accept and never answer */
  });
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

function build(requestTimeoutSeconds?: number): HelioApi {
  const config: HelioConfig = { baseUrl: origin, pat: "pat-abc", requestTimeoutSeconds };
  const client = new HelioHttpClient(config, {
    fetchImpl: (url: string, init: HelioRequestInit) => fetch(url, init),
    sleep: () => Promise.resolve(),
    warn: () => {},
    startTimer: (ms, onFire) => {
      const timer: FakeTimer = {
        ms,
        cleared: false,
        fire: () => {
          if (!timer.cleared) onFire();
        },
      };
      timers.push(timer);
      return () => {
        timer.cleared = true;
      };
    },
  });
  return new HelioApi(client);
}

async function firstTimer(): Promise<FakeTimer> {
  for (let i = 0; i < 200 && timers.length === 0; i++) {
    await new Promise((resolve) => setTimeout(resolve, 5));
  }
  const timer = timers[0];
  if (!timer) throw new Error("no timer was started");
  return timer;
}

type Call = (api: HelioApi) => Promise<unknown>;

const longCalls: [string, Call][] = [
  ["runPipeline (real)", (api) => api.runPipeline("p1")],
  ["runPipeline (dry)", (api) => api.runPipeline("p1", true)],
  [
    "createCsvDataSource({content})",
    (api) => api.createCsvDataSource({ name: "n", content: "a,b\n1,2\n" }),
  ],
  [
    "applyPipelineProposal",
    (api) => api.applyPipelineProposal({} as Parameters<HelioApi["applyPipelineProposal"]>[0]),
  ],
  [
    "applyCombinedProposal",
    (api) => api.applyCombinedProposal({} as Parameters<HelioApi["applyCombinedProposal"]>[0]),
  ],
];

const defaultCalls: [string, Call][] = [
  [
    "applyProposal (dashboard-only apply)",
    (api) => api.applyProposal({} as Parameters<HelioApi["applyProposal"]>[0]),
  ],
  ["a plain read (listDataSources)", (api) => api.listDataSources()],
  [
    "uploadImage",
    (api) => api.uploadImage({ content: Buffer.from("x").toString("base64"), filename: "a.png" }),
  ],
  [
    "createCsvDataSource({sourceUrl})",
    (api) => api.createCsvDataSource({ name: "n", sourceUrl: "https://example.test/a.csv" }),
  ],
];

describe("calls with the 120 s floor", () => {
  it.each(longCalls)("%s requests 120 s at the default configuration", async (_n, call) => {
    const pending = call(build());
    const settled = pending.catch((e: unknown) => e);
    const timer = await firstTimer();
    expect(timer.ms).toBe(120_000);
    timer.fire();
    const err = await settled;
    expect(err).toBeInstanceOf(HelioTimeoutError);
    expect((err as HelioTimeoutError).timeoutSeconds).toBe(120);
    expect((err as HelioTimeoutError).message).toContain("120s");
  });

  it.each(longCalls)("%s requests the larger configured 200 s", async (_n, call) => {
    const settled = call(build(200)).catch((e: unknown) => e);
    const timer = await firstTimer();
    expect(timer.ms).toBe(200_000);
    timer.fire();
    const err = await settled;
    expect((err as HelioTimeoutError).timeoutSeconds).toBe(200);
  });
});

describe("calls without the floor keep the configured timeout", () => {
  it.each(defaultCalls)("%s requests 30 s at the default configuration", async (_n, call) => {
    const settled = call(build()).catch((e: unknown) => e);
    const timer = await firstTimer();
    expect(timer.ms).toBe(30_000);
    timer.fire();
    expect(await settled).toBeInstanceOf(HelioTimeoutError);
  });
});
