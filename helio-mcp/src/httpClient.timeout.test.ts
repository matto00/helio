/**
 * HEL-1163 -- every Helio request is bounded in time and cancellable.
 *
 * The timer, fetch and sleep are all injected: nothing here waits in real time. The timer
 * double records the duration it was asked for and fires only when a test says so.
 */

import { HelioApi } from "./helioApi.js";
import {
  HelioApiError,
  HelioAuthError,
  HelioHttpClient,
  HelioTimeoutError,
  runWithRateLimitScope,
  type HelioRequestInit,
} from "./httpClient.js";
import type { HelioConfig } from "./config.js";

const BASE = "https://helio.test";
const CANCELLED = "tool invocation cancelled while waiting for the Helio backend";

function configWith(requestTimeoutSeconds?: number): HelioConfig {
  return { baseUrl: BASE, pat: "pat-abc", requestTimeoutSeconds };
}

interface FakeTimer {
  ms: number;
  cleared: boolean;
  fire: () => void;
}

function timers() {
  const all: FakeTimer[] = [];
  const startTimer = (ms: number, onFire: () => void) => {
    const timer: FakeTimer = {
      ms,
      cleared: false,
      fire: () => {
        if (!timer.cleared) onFire();
      },
    };
    all.push(timer);
    return () => {
      timer.cleared = true;
    };
  };
  const first = (): FakeTimer => {
    const timer = all[0];
    if (!timer) throw new Error("no timer was started");
    return timer;
  };
  return { all, startTimer, first };
}

function reply(status: number, body: unknown, extra: Record<string, unknown> = {}) {
  return {
    status,
    statusText: String(status),
    ok: status >= 200 && status < 300,
    headers: { get: () => null },
    json: async () => body,
    text: async () => (body === undefined ? "" : JSON.stringify(body)),
    ...extra,
  } as unknown as Response;
}

const flush = () => new Promise((resolve) => setImmediate(resolve));

function build(
  fetchImpl: (url: string, init: HelioRequestInit) => Promise<Response>,
  requestTimeoutSeconds?: number,
) {
  const t = timers();
  const deps = {
    fetchImpl,
    sleep: () => Promise.resolve(),
    warn: () => {},
    startTimer: t.startTimer,
  };
  const client = new HelioHttpClient(configWith(requestTimeoutSeconds), deps);
  return { client, t };
}

const never = () => new Promise<Response>(() => {});

describe("request timeout", () => {
  it("rejects with HelioTimeoutError exactly when the timer fires at the configured limit", async () => {
    const { client, t } = build(never, 7);
    let settled = false;
    const pending = client.get("/api/x").then(
      () => (settled = true),
      () => (settled = true),
    );
    await flush();
    expect(t.all).toHaveLength(1);
    expect(t.first().ms).toBe(7_000);
    expect(settled).toBe(false);
    t.first().fire();
    await pending;
    expect(settled).toBe(true);
  });

  it("the rejection is a HelioTimeoutError with status 0 and the configured seconds", async () => {
    const { client, t } = build(never, 7);
    const pending = client.get("/api/x").catch((e: unknown) => e);
    await flush();
    t.first().fire();
    const err = await pending;
    expect(err).toBeInstanceOf(HelioTimeoutError);
    expect(err).toBeInstanceOf(HelioApiError);
    expect((err as HelioApiError).status).toBe(0);
    expect((err as HelioTimeoutError).timeoutSeconds).toBe(7);
  });

  it("defaults to 30 seconds when the config sets none", async () => {
    const { client, t } = build(never);
    void client.get("/api/x").catch(() => {});
    await flush();
    expect(t.first().ms).toBe(30_000);
  });

  it("a stalled body read after the headers arrive times out the same way", async () => {
    const stalled = reply(200, {}, { text: () => new Promise<string>(() => {}) });
    const { client, t } = build(() => Promise.resolve(stalled), 5);
    const pending = client.get("/api/x").catch((e: unknown) => e);
    await flush();
    t.first().fire();
    expect(await pending).toBeInstanceOf(HelioTimeoutError);
  });

  it("clears the timer on success (no leaked timer)", async () => {
    const { client, t } = build(() => Promise.resolve(reply(200, { ok: 1 })));
    await expect(client.get("/api/x")).resolves.toEqual({ ok: 1 });
    expect(t.all).toHaveLength(1);
    expect(t.first().cleared).toBe(true);
  });

  it("clears the timer when the request fails", async () => {
    const { client, t } = build(() => Promise.resolve(reply(500, { message: "boom" })));
    await expect(client.get("/api/x")).rejects.toBeInstanceOf(HelioApiError);
    expect(t.all.every((x) => x.cleared)).toBe(true);
  });

  it("gives fetch a signal that is aborted on timeout; the message names seconds, never the base URL", async () => {
    let seen: AbortSignal | undefined;
    const { client, t } = build((_url, init) => {
      seen = init.signal;
      return never();
    }, 3);
    const pending = client.get("/api/x").catch((e: unknown) => e);
    await flush();
    expect(seen).toBeDefined();
    expect(seen?.aborted).toBe(false);
    t.first().fire();
    const err = (await pending) as Error;
    expect(seen?.aborted).toBe(true);
    expect(err.message).toContain("3s");
    expect(err.message).toContain("GET");
    expect(err.message).toContain("/api/x");
    expect(err.message).not.toContain("helio.test");
    expect(err.message).not.toContain(BASE);
  });

  it("a real fetch that rejects because of our abort maps to the timeout, not the unreachable error", async () => {
    const { client, t } = build((_url, init) => {
      const signal = init.signal;
      return new Promise<Response>((_resolve, reject) => {
        signal?.addEventListener("abort", () => reject(new Error("This operation was aborted")));
      });
    }, 3);
    const pending = client.get("/api/x").catch((e: unknown) => e);
    await flush();
    t.first().fire();
    const err = await pending;
    expect(err).toBeInstanceOf(HelioTimeoutError);
    expect((err as Error).message).not.toContain("Could not reach");
  });

  it("each retry attempt gets its own timer (the 429 sleep is outside the window)", async () => {
    const responses = [
      reply(429, { message: "slow down" }, { headers: { get: () => "1" } }),
      reply(200, { ok: 1 }),
    ];
    const { client, t } = build(() => Promise.resolve(responses.shift() as Response));
    await expect(client.get("/api/x")).resolves.toEqual({ ok: 1 });
    expect(t.all).toHaveLength(2);
    expect(t.all.every((x) => x.cleared)).toBe(true);
  });
});

describe("invocation cancellation", () => {
  it("aborts the in-flight fetch and rejects with the cancellation error", async () => {
    const controller = new AbortController();
    let seen: AbortSignal | undefined;
    const { client } = build((_url, init) => {
      seen = init.signal;
      return never();
    });
    const pending = runWithRateLimitScope(controller.signal, () =>
      client.get("/api/x").catch((e: unknown) => e),
    );
    await flush();
    expect(seen?.aborted).toBe(false);
    controller.abort();
    const err = await pending;
    expect(seen?.aborted).toBe(true);
    expect(err).toBeInstanceOf(HelioApiError);
    expect(err).not.toBeInstanceOf(HelioTimeoutError);
    expect((err as HelioApiError).status).toBe(0);
    expect((err as HelioApiError).message).toBe(CANCELLED);
  });

  it("a fetch rejecting because of the cancel maps to the cancellation error", async () => {
    const controller = new AbortController();
    const { client } = build((_url, init) => {
      const signal = init.signal;
      return new Promise<Response>((_resolve, reject) => {
        signal?.addEventListener("abort", () => reject(new Error("aborted")));
      });
    });
    const pending = runWithRateLimitScope(controller.signal, () =>
      client.get("/api/x").catch((e: unknown) => e),
    );
    await flush();
    controller.abort();
    expect(((await pending) as Error).message).toBe(CANCELLED);
  });

  it("an already-aborted signal never fetches", async () => {
    const controller = new AbortController();
    controller.abort();
    const fetchImpl = jest.fn(never);
    const { client } = build(fetchImpl);
    const err = await runWithRateLimitScope(controller.signal, () =>
      client.get("/api/x").catch((e: unknown) => e),
    );
    expect(fetchImpl).not.toHaveBeenCalled();
    expect((err as HelioApiError).message).toBe(CANCELLED);
  });
});

describe("model-backed routes", () => {
  function apiWith(requestTimeoutSeconds?: number) {
    const { client, t } = build(never, requestTimeoutSeconds);
    return { api: new HelioApi(client), client, t };
  }

  it("ask uses 120 s", async () => {
    const { api, t } = apiWith();
    void api.askDashboard("d1", "why?").catch(() => {});
    await flush();
    expect(t.first().ms).toBe(120_000);
  });

  it("refinements use 120 s", async () => {
    const { api, t } = apiWith();
    void api
      .proposePatchSet({ target: { kind: "dashboard", id: "d1" }, message: "m" })
      .catch(() => {});
    await flush();
    expect(t.first().ms).toBe(120_000);
  });

  it("a configured value below 120 s never lowers the model-route floor", async () => {
    const { api, t } = apiWith(10);
    void api.askDashboard("d1", "why?").catch(() => {});
    await flush();
    expect(t.first().ms).toBe(120_000);
  });

  it("a configured 200 s wins over the 120 s floor", async () => {
    const { api, t } = apiWith(200);
    void api.askDashboard("d1", "why?").catch(() => {});
    await flush();
    expect(t.first().ms).toBe(200_000);
  });

  it("an ordinary route uses the configured value", async () => {
    const { client, t } = apiWith(45);
    void client.get("/api/dashboards").catch(() => {});
    await flush();
    expect(t.first().ms).toBe(45_000);
  });

  it("an ordinary POST does not get the floor", async () => {
    const { client, t } = apiWith(10);
    void client.post("/api/dashboards", {}).catch(() => {});
    await flush();
    expect(t.first().ms).toBe(10_000);
  });
});

describe("success body", () => {
  it("an empty 200 resolves undefined", async () => {
    const { client } = build(() => Promise.resolve(reply(200, undefined)));
    await expect(client.get("/api/x")).resolves.toBeUndefined();
  });

  it("a whitespace-only 200 resolves undefined", async () => {
    const { client } = build(() => Promise.resolve(reply(200, {}, { text: async () => "  \n" })));
    await expect(client.get("/api/x")).resolves.toBeUndefined();
  });

  it("a non-JSON 200 rejects with a HelioApiError carrying the status and URL, not a SyntaxError", async () => {
    const html = "<html><body>Bad gateway page</body></html>";
    const response = reply(
      200,
      {},
      {
        text: async () => html,
        headers: { get: (n: string) => (n.toLowerCase() === "content-type" ? "text/html" : null) },
      },
    );
    const { client } = build(() => Promise.resolve(response));
    const err = await client.get("/api/x").catch((e: unknown) => e);
    expect(err).toBeInstanceOf(HelioApiError);
    expect(err).not.toBeInstanceOf(SyntaxError);
    expect((err as HelioApiError).status).toBe(200);
    expect((err as HelioApiError).url).toBe(`${BASE}/api/x`);
    expect((err as Error).message).toContain("not JSON");
    expect((err as Error).message).toContain("text/html");
    expect((err as Error).message).not.toContain("Bad gateway page");
  });

  it("a 204 still resolves undefined without reading the body", async () => {
    const text = jest.fn(async () => "");
    const { client } = build(() => Promise.resolve(reply(204, undefined, { text })));
    await expect(client.delete("/api/x")).resolves.toBeUndefined();
    expect(text).not.toHaveBeenCalled();
  });
});

describe("discarded bodies", () => {
  it("cancels the 401 body before throwing", async () => {
    const cancel = jest.fn(() => Promise.resolve());
    const { client } = build(() => Promise.resolve(reply(401, {}, { body: { cancel } })));
    await expect(client.get("/api/x")).rejects.toBeInstanceOf(HelioAuthError);
    expect(cancel).toHaveBeenCalledTimes(1);
  });

  it("a 401 body cancel that never settles does not hang the 401 path", async () => {
    const cancel = jest.fn(() => new Promise<void>(() => {}));
    const { client } = build(() => Promise.resolve(reply(401, {}, { body: { cancel } })));
    await expect(client.get("/api/x")).rejects.toBeInstanceOf(HelioAuthError);
  });

  it("a 401 body cancel that rejects does not surface", async () => {
    const cancel = jest.fn(() => Promise.reject(new Error("x")));
    const { client } = build(() => Promise.resolve(reply(401, {}, { body: { cancel } })));
    await expect(client.get("/api/x")).rejects.toBeInstanceOf(HelioAuthError);
  });

  it("a retried 429 body is fully read before the retry", async () => {
    const order: string[] = [];
    const throttled = reply(
      429,
      { message: "slow" },
      {
        headers: { get: () => "1" },
        json: async () => {
          order.push("read-429-body");
          return { message: "slow" };
        },
      },
    );
    const responses = [throttled, reply(200, { ok: 1 })];
    const { client } = build(() => {
      order.push("fetch");
      return Promise.resolve(responses.shift() as Response);
    });
    await client.get("/api/x");
    expect(order).toEqual(["fetch", "read-429-body", "fetch"]);
  });
});
