import { AxiosError, type AxiosResponse } from "axios";

import * as authService from "../services/authService";
import { makeStore, testUser } from "../test/authSliceFixtures";
import { clearAuth, rehydrateAuth, setAuth, setUnavailable } from "./authSlice";

jest.mock("../services/authService");

const mocked = jest.mocked(authService);

function httpError(status: number, headers: Record<string, string> = {}): AxiosError {
  const response = { status, headers, data: {}, statusText: "", config: {} } as AxiosResponse;
  return new AxiosError(`HTTP ${status}`, "ERR_BAD_RESPONSE", undefined, undefined, response);
}

function networkError(): AxiosError {
  return new AxiosError("Network Error", "ERR_NETWORK");
}

function timeoutError(): AxiosError {
  return new AxiosError("timeout of 30000ms exceeded", "ECONNABORTED");
}

const statusOf = (store: ReturnType<typeof makeStore>): string => store.getState().auth.status;

/** Starts a check and returns the settled promise plus the times (ms since start) each request was sent. */
function startCheck() {
  const store = makeStore();
  const started = Date.now();
  const sentAt: number[] = [];
  mocked.getMeRequest.mockImplementation(() => {
    sentAt.push(Date.now() - started);
    const next = script.shift();
    if (next === undefined) throw new Error("script exhausted");
    return next instanceof Error ? Promise.reject(next) : Promise.resolve(next);
  });
  const done = store.dispatch(rehydrateAuth());
  return { store, done, sentAt };
}

let script: Array<Error | typeof testUser> = [];
let random = 0;

beforeEach(() => {
  jest.useFakeTimers();
  script = [];
  random = 0;
  jest.spyOn(Math, "random").mockImplementation(() => random);
  mocked.getMeRequest.mockReset();
});

afterEach(() => {
  jest.useRealTimers();
  jest.restoreAllMocks();
});

describe("the session check (rehydrateAuth)", () => {
  it("200 signs in after one request", async () => {
    script = [testUser];
    const { store, done, sentAt } = startCheck();
    await done;
    expect(statusOf(store)).toBe("authenticated");
    expect(store.getState().auth.currentUser).toEqual(testUser);
    expect(sentAt).toEqual([0]);
  });

  it("401 signs out at once: one request, no timer waited", async () => {
    script = [httpError(401)];
    const { store, done, sentAt } = startCheck();
    await done; // no timer advance: a retry or a delay would hang here
    expect(statusOf(store)).toBe("unauthenticated");
    expect(sentAt).toEqual([0]);
  });

  it("429 with Retry-After: 7 waits at least 7 s, stays loading, then signs in", async () => {
    script = [httpError(429, { "retry-after": "7" }), testUser];
    const { store, done, sentAt } = startCheck();
    await jest.advanceTimersByTimeAsync(6999);
    expect(statusOf(store)).toBe("loading");
    expect(sentAt).toEqual([0]);
    await jest.advanceTimersByTimeAsync(1);
    await done;
    expect(sentAt).toEqual([0, 7000]);
    expect(statusOf(store)).toBe("authenticated");
  });

  it("adds 0-3 s of jitter on top of Retry-After, never less than asked", async () => {
    random = 0.999;
    script = [httpError(429, { "retry-after": "7" }), testUser];
    const { done, sentAt } = startCheck();
    await jest.advanceTimersByTimeAsync(10000);
    await done;
    expect(sentAt[1]).toBeGreaterThanOrEqual(7000);
    expect(sentAt[1]).toBeLessThanOrEqual(10000);
    expect(sentAt[1]).toBeGreaterThan(9900);
  });

  it.each([["Wed, 21 Oct 2026 07:28:00 GMT"], ["-3"], ["1.5"], ["soon"], [""]])(
    "a Retry-After that is not whole non-negative seconds (%p) falls back to backoff",
    async (value) => {
      script = [httpError(429, { "retry-after": value }), testUser];
      const { done, sentAt } = startCheck();
      await jest.advanceTimersByTimeAsync(1000);
      await done;
      expect(sentAt).toEqual([0, 500]); // first backoff 1 s, half fixed, jitter 0
    },
  );

  it("a 429 with no Retry-After backs off", async () => {
    script = [httpError(429), testUser];
    const { done, sentAt } = startCheck();
    await jest.advanceTimersByTimeAsync(1000);
    await done;
    expect(sentAt).toEqual([0, 500]);
  });

  it.each([
    ["503", () => httpError(503)],
    ["500", () => httpError(500)],
    ["408", () => httpError(408)],
    ["a network error", networkError],
    ["a timeout", timeoutError],
  ])("%s is retried and never signs out", async (_name, make) => {
    script = [make(), testUser];
    const { store, done } = startCheck();
    await jest.advanceTimersByTimeAsync(1000);
    expect(statusOf(store)).not.toBe("unauthenticated");
    await done;
    expect(statusOf(store)).toBe("authenticated");
  });

  it.each([
    ["a 403", () => httpError(403)],
    ["a 404", () => httpError(404)],
    ["a non-Axios error", () => new Error("boom")],
  ])("%s is unavailable at once, never a sign-out", async (_name, make) => {
    script = [make()];
    const { store, done, sentAt } = startCheck();
    await done;
    expect(statusOf(store)).toBe("unavailable");
    expect(sentAt).toEqual([0]);
  });

  it("makes at most 5 attempts with backoff 1, 2, 4, 8 s (equal jitter: half fixed)", async () => {
    script = [httpError(503), httpError(503), httpError(503), httpError(503), httpError(503)];
    const { store, done, sentAt } = startCheck();
    await jest.advanceTimersByTimeAsync(60000);
    await done;
    expect(sentAt).toEqual([0, 500, 1500, 3500, 7500]);
    expect(statusOf(store)).toBe("unavailable");
    expect(store.getState().auth.currentUser).toBeNull();
  });

  it("jitter spans the other half of each backoff", async () => {
    random = 1;
    script = [httpError(503), httpError(503), httpError(503), httpError(503), httpError(503)];
    const { done, sentAt } = startCheck();
    await jest.advanceTimersByTimeAsync(60000);
    await done;
    expect(sentAt).toEqual([0, 1000, 3000, 7000, 15000]);
  });

  it("stops at once when the next wait would end more than 75 s after the start", async () => {
    random = 1; // Retry-After 60 + 3 s = 63 s
    script = [httpError(429, { "retry-after": "60" }), httpError(429, { "retry-after": "60" })];
    const { store, done, sentAt } = startCheck();
    await jest.advanceTimersByTimeAsync(63000);
    await done; // would hang on a 63 s second wait
    expect(sentAt).toEqual([0, 63000]);
    expect(statusOf(store)).toBe("unavailable");
  });

  it("a 401 on a later attempt signs out", async () => {
    script = [httpError(503), httpError(401)];
    const { store, done } = startCheck();
    await jest.advanceTimersByTimeAsync(1000);
    await done;
    expect(statusOf(store)).toBe("unauthenticated");
  });

  it("setUnavailable only applies while the check is still the thing deciding (status loading)", () => {
    const store = makeStore();
    store.dispatch(setAuth({ user: testUser }));
    store.dispatch(setUnavailable());
    expect(statusOf(store)).toBe("authenticated");
    store.dispatch(clearAuth());
    store.dispatch(setUnavailable());
    expect(statusOf(store)).toBe("unauthenticated");
  });

  it("never reports unauthenticated while retries are pending", async () => {
    script = [networkError(), networkError(), testUser];
    const { store, done } = startCheck();
    const seen = new Set<string>();
    const unsubscribe = store.subscribe(() => seen.add(statusOf(store)));
    await jest.advanceTimersByTimeAsync(5000);
    await done;
    unsubscribe();
    expect(seen.has("unauthenticated")).toBe(false);
  });
});
