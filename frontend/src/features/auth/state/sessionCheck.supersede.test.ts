import { AxiosError, type AxiosResponse } from "axios";

import type { LoginResult, User } from "../types/user";

// HEL-1577 D5 / D5a / D5b against the REAL store. The session epoch is module-global and bumped only by the real
// store's middleware, so every test loads a fresh copy of the modules (`jest.resetModules`) to start at epoch 0.

jest.mock("../services/authService");

const userA: User = {
  id: "user-a",
  email: "a@example.test",
  displayName: "A",
  avatarUrl: null,
  createdAt: "2026-01-01T00:00:00Z",
  tier: "free",
};
const userB: User = { ...userA, id: "user-b", email: "b@example.test", displayName: "B" };
const sessionB = { expiresAt: "2026-12-31T00:00:00Z", user: userB };
const challenge = { mfaRequired: true as const, challengeToken: "tok-1" };

const KEPT_KEY = "helio.pipelineDraft.p1";

function httpError(status: number): AxiosError {
  const response = { status, headers: {}, data: {}, statusText: "", config: {} } as AxiosResponse;
  return new AxiosError(`HTTP ${status}`, "ERR_BAD_RESPONSE", undefined, undefined, response);
}

function load() {
  // The store first, as `main.tsx` does: the slice, store and listeners import each other.
  const { store } = require("../../../store/store") as typeof import("../../../store/store");
  const service = require("../services/authService") as typeof import("../services/authService");
  const slice = require("./authSlice") as typeof import("./authSlice");
  const warm =
    require("../../dashboards/tabs/warm/clearWarmHook") as typeof import("../../dashboards/tabs/warm/clearWarmHook");
  const keptDraft =
    require("../../pipelines/state/keptDraft") as typeof import("../../pipelines/state/keptDraft");
  const epoch =
    require("../../../shared/session/sessionEpoch") as typeof import("../../../shared/session/sessionEpoch");
  const warmClear = jest.fn().mockResolvedValue(undefined);
  warm.registerClearWarmHook(warmClear);
  keptDraft.writeKeptDraft("p1", {
    overlay: { version: 4, ops: [], configs: {}, enabled: {}, outputEdits: {} },
    base: "sig",
  });
  return { service: jest.mocked(service), slice, store, warmClear, epoch };
}

type Loaded = ReturnType<typeof load>;
const statusOf = (l: Loaded): string => l.store.getState().auth.status;

beforeEach(() => {
  jest.resetModules();
  jest.useFakeTimers();
  window.sessionStorage.clear();
  window.localStorage.clear();
  // Math.random is deliberately NOT mocked: RTK's listener middleware keys its listeners by nanoid(), so a constant
  // random source makes every listener of the real store overwrite the others. Waits here are covered by advancing 5 s.
});

afterEach(() => {
  jest.useRealTimers();
  jest.restoreAllMocks();
});

/** Starts a check whose first request fails with a 503 and whose retry would answer 401; returns once it is waiting. */
async function startWaitingCheck(l: Loaded) {
  l.service.getMeRequest.mockRejectedValueOnce(httpError(503)).mockRejectedValue(httpError(401));
  const done = l.store.dispatch(l.slice.rehydrateAuth());
  await jest.advanceTimersByTimeAsync(10);
  expect(statusOf(l)).toBe("loading");
  expect(l.service.getMeRequest).toHaveBeenCalledTimes(1);
  return { done }; // wrapped: a bare promise would be awaited (flattened) by the caller
}

describe("a sign-in over an unresolved session check (D5, D5a)", () => {
  const signIns: Array<[string, (l: Loaded) => Promise<unknown>]> = [
    [
      "login",
      (l) => {
        l.service.loginRequest.mockResolvedValue(sessionB);
        return l.store.dispatch(l.slice.login({ email: "b@example.test", password: "pass1234" }));
      },
    ],
    [
      "register",
      (l) => {
        l.service.registerRequest.mockResolvedValue(sessionB);
        return l.store.dispatch(
          l.slice.register({ email: "b@example.test", password: "pass1234" }),
        );
      },
    ],
    [
      "OAuth callback",
      (l) => {
        l.service.oauthCallbackRequest.mockResolvedValue(sessionB as LoginResult);
        return l.store.dispatch(l.slice.handleOAuthCallback({ code: "c" }));
      },
    ],
  ];

  it.each(signIns)(
    "%s discards the earlier session's state before B's session lands, and a later 401 changes nothing",
    async (_name, signIn) => {
      const l = load();
      const { done: check } = await startWaitingCheck(l);
      expect(window.sessionStorage.getItem(KEPT_KEY)).not.toBeNull();

      await signIn(l);

      expect(window.sessionStorage.getItem(KEPT_KEY)).toBeNull();
      expect(l.warmClear).toHaveBeenCalled();
      expect(statusOf(l)).toBe("authenticated");
      expect(l.store.getState().auth.currentUser?.id).toBe("user-b");

      await jest.advanceTimersByTimeAsync(5000);
      await check;
      expect(l.service.getMeRequest).toHaveBeenCalledTimes(1); // the superseded loop never sent its retry
      expect(statusOf(l)).toBe("authenticated");
      expect(l.store.getState().auth.currentUser?.id).toBe("user-b");
    },
  );

  it("a sign-in that lands while the FIRST request is in flight is not undone by that request's 401", async () => {
    const l = load();
    let fail: (e: Error) => void = () => undefined;
    l.service.getMeRequest.mockReturnValue(new Promise<User>((_, reject) => (fail = reject)));
    const check = l.store.dispatch(l.slice.rehydrateAuth());
    l.service.loginRequest.mockResolvedValue(sessionB);
    await l.store.dispatch(l.slice.login({ email: "b@example.test", password: "pass1234" }));
    fail(httpError(401));
    await check;
    expect(statusOf(l)).toBe("authenticated");
    expect(l.store.getState().auth.currentUser?.id).toBe("user-b");
  });

  it("a sign-in that lands while the FIRST request is in flight is not replaced by that request's late 200", async () => {
    const l = load();
    let answer: (u: User) => void = () => undefined;
    l.service.getMeRequest.mockReturnValue(new Promise<User>((resolve) => (answer = resolve)));
    const check = l.store.dispatch(l.slice.rehydrateAuth());
    l.service.loginRequest.mockResolvedValue(sessionB);
    await l.store.dispatch(l.slice.login({ email: "b@example.test", password: "pass1234" }));
    answer(userA);
    await check;
    expect(statusOf(l)).toBe("authenticated");
    expect(l.store.getState().auth.currentUser?.id).toBe("user-b");
  });

  it("an MFA challenge is kept (not cleared by the check's 401), and A's state is gone", async () => {
    const l = load();
    const { done: check } = await startWaitingCheck(l);
    l.service.loginRequest.mockResolvedValue(challenge);
    await l.store.dispatch(l.slice.login({ email: "b@example.test", password: "pass1234" }));
    expect(window.sessionStorage.getItem(KEPT_KEY)).toBeNull();
    expect(l.store.getState().auth.mfaChallenge).toEqual({ challengeToken: "tok-1" });

    await jest.advanceTimersByTimeAsync(5000);
    await check;
    expect(l.store.getState().auth.mfaChallenge).toEqual({ challengeToken: "tok-1" });
  });

  it("signing in and out while the check waits leaves the user signed out when the retry answers 200", async () => {
    const l = load();
    l.service.getMeRequest.mockRejectedValueOnce(httpError(503)).mockResolvedValue(userA);
    const check = l.store.dispatch(l.slice.rehydrateAuth());
    await jest.advanceTimersByTimeAsync(10);
    l.service.loginRequest.mockResolvedValue(sessionB);
    l.service.logoutRequest.mockResolvedValue(undefined);
    await l.store.dispatch(l.slice.login({ email: "b@example.test", password: "pass1234" }));
    await l.store.dispatch(l.slice.logout());
    expect(statusOf(l)).toBe("unauthenticated");

    await jest.advanceTimersByTimeAsync(5000);
    await check;
    expect(statusOf(l)).toBe("unauthenticated");
    expect(l.store.getState().auth.currentUser).toBeNull();
  });

  it("a FAILED login clears nothing: the epoch, the kept draft and the warm cache are untouched", async () => {
    const l = load();
    const { done: check } = await startWaitingCheck(l);
    l.service.loginRequest.mockRejectedValue(httpError(401));
    await l.store.dispatch(l.slice.login({ email: "b@example.test", password: "wrong" }));
    expect(l.epoch.getSessionEpoch()).toBe(0);
    expect(window.sessionStorage.getItem(KEPT_KEY)).not.toBeNull();
    expect(l.warmClear).not.toHaveBeenCalled();
    expect(statusOf(l)).toBe("loading");
    await jest.advanceTimersByTimeAsync(5000);
    await check; // the retry's 401 now ends the check normally
    expect(statusOf(l)).toBe("unauthenticated");
  });

  it("does not run the discard again once a session has ended (epoch above 0)", async () => {
    const l = load();
    l.store.dispatch(l.slice.clearAuth());
    l.warmClear.mockClear();
    l.service.loginRequest.mockResolvedValue(sessionB);
    await l.store.dispatch(l.slice.login({ email: "b@example.test", password: "pass1234" }));
    expect(l.warmClear).not.toHaveBeenCalled();
    expect(statusOf(l)).toBe("authenticated");
  });
});

describe("a rejected sign-in after the check confirmed the session (D5b)", () => {
  const rejections: Array<[string, (l: Loaded) => Promise<unknown>]> = [
    [
      "login",
      (l) => {
        l.service.loginRequest.mockRejectedValue(httpError(401));
        return l.store.dispatch(l.slice.login({ email: "a@example.test", password: "wrong" }));
      },
    ],
    [
      "register",
      (l) => {
        l.service.registerRequest.mockRejectedValue(httpError(409));
        return l.store.dispatch(
          l.slice.register({ email: "a@example.test", password: "pass1234" }),
        );
      },
    ],
    [
      "OAuth callback",
      (l) => {
        l.service.oauthCallbackRequest.mockRejectedValue(httpError(400));
        return l.store.dispatch(l.slice.handleOAuthCallback({ code: "c" }));
      },
    ],
  ];

  it.each(rejections)(
    "%s rejected AFTER the check answered 200: stays signed in",
    async (_n, reject) => {
      const l = load();
      l.service.getMeRequest.mockResolvedValue(userA);
      await l.store.dispatch(l.slice.rehydrateAuth());
      await reject(l);
      expect(statusOf(l)).toBe("authenticated");
      expect(l.store.getState().auth.currentUser?.id).toBe("user-a");
    },
  );

  it.each(rejections)(
    "%s rejected BEFORE the check answers 200: stays signed in",
    async (_n, reject) => {
      const l = load();
      let answer: (u: User) => void = () => undefined;
      l.service.getMeRequest.mockReturnValue(new Promise<User>((resolve) => (answer = resolve)));
      const check = l.store.dispatch(l.slice.rehydrateAuth());
      await reject(l);
      answer(userA);
      await check;
      expect(statusOf(l)).toBe("authenticated");
    },
  );
});
