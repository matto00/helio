import { store } from "../../../store/store";

import * as authService from "../services/authService";
import {
  authReducer,
  clearAuth,
  handleOAuthCallback,
  login,
  logout,
  register,
  rehydrateAuth,
  setAuth,
  verifyMfa,
} from "./authSlice";
import {
  makeStore,
  testAuthResponse,
  testMfaRequiredResponse,
  testUser,
  unauthorizedError,
} from "../test/authSliceFixtures";

jest.mock("../services/authService");

const mockedAuthService = jest.mocked(authService);

describe("authSlice reducers", () => {
  it("setAuth sets user and status to authenticated", () => {
    const state = authReducer(undefined, setAuth({ user: testUser }));
    expect(state.currentUser).toEqual(testUser);
    expect(state.status).toBe("authenticated");
  });

  it("clearAuth clears user and sets status to unauthenticated", () => {
    const preloaded = authReducer(undefined, setAuth({ user: testUser }));
    const state = authReducer(preloaded, clearAuth());
    expect(state.currentUser).toBeNull();
    expect(state.status).toBe("unauthenticated");
  });
});

describe("rehydrateAuth thunk", () => {
  // HEL-287: identity is the httpOnly `helio_session` cookie (attaches
  // automatically via httpClient's withCredentials) — rehydrateAuth calls
  // GET /api/auth/me unconditionally and lets the response decide the
  // outcome; there is no sessionStorage token to gate the call on.

  it("sets unauthenticated when getMeRequest rejects (no valid session cookie)", async () => {
    mockedAuthService.getMeRequest.mockRejectedValue(unauthorizedError());

    const store = makeStore();
    await store.dispatch(rehydrateAuth());

    expect(store.getState().auth.status).toBe("unauthenticated");
    expect(store.getState().auth.currentUser).toBeNull();
  });

  it("sets authenticated when getMeRequest succeeds (valid session cookie)", async () => {
    mockedAuthService.getMeRequest.mockResolvedValue(testUser);

    const store = makeStore();
    await store.dispatch(rehydrateAuth());

    expect(store.getState().auth.status).toBe("authenticated");
    expect(store.getState().auth.currentUser).toEqual(testUser);
  });
});

describe("submitStatus / status decoupling (F-091)", () => {
  // The submit button's loading state used to be derived from `status`,
  // which rehydrateAuth.pending also sets on every app mount — so a
  // genuinely fresh visitor saw "Signing in…" until GET /api/auth/me
  // resolved. submitStatus is now the only field login/register touch.

  it("login.pending sets submitStatus without touching status", () => {
    mockedAuthService.loginRequest.mockResolvedValue(testAuthResponse);
    const store = makeStore();

    const pending = store.dispatch(login({ email: "test@example.com", password: "pass1234" }));

    expect(store.getState().auth.submitStatus).toBe("loading");
    expect(store.getState().auth.status).toBe("idle");

    return pending;
  });

  it("register.pending sets submitStatus without touching status", () => {
    mockedAuthService.registerRequest.mockResolvedValue(testAuthResponse);
    const store = makeStore();

    const pending = store.dispatch(register({ email: "test@example.com", password: "pass1234" }));

    expect(store.getState().auth.submitStatus).toBe("loading");
    expect(store.getState().auth.status).toBe("idle");

    return pending;
  });

  it("rehydrateAuth.pending sets status without touching submitStatus", () => {
    mockedAuthService.getMeRequest.mockResolvedValue(testUser);
    const store = makeStore();

    const pending = store.dispatch(rehydrateAuth());

    expect(store.getState().auth.status).toBe("loading");
    expect(store.getState().auth.submitStatus).toBe("idle");

    return pending;
  });

  it("resets submitStatus to idle after a failed login", async () => {
    const axiosError = Object.assign(new Error("Unauthorized"), {
      isAxiosError: true,
      response: { data: { message: "Invalid email or password" } },
    });
    mockedAuthService.loginRequest.mockRejectedValue(axiosError);
    const store = makeStore();

    await store.dispatch(login({ email: "x@x.com", password: "wrong" }));

    expect(store.getState().auth.submitStatus).toBe("idle");
  });

  it("resets submitStatus to idle after a successful login", async () => {
    mockedAuthService.loginRequest.mockResolvedValue(testAuthResponse);
    const store = makeStore();

    await store.dispatch(login({ email: "test@example.com", password: "pass1234" }));

    expect(store.getState().auth.submitStatus).toBe("idle");
  });
});

describe("login thunk", () => {
  it("sets authenticated state on successful login", async () => {
    mockedAuthService.loginRequest.mockResolvedValue(testAuthResponse);
    const store = makeStore();

    await store.dispatch(login({ email: "test@example.com", password: "pass1234" }));

    expect(store.getState().auth.status).toBe("authenticated");
    expect(store.getState().auth.currentUser).toEqual(testUser);
  });

  // HEL-1577 D5b: a rejected login says nothing about the session, so `status` stays what the session check made it
  // (it used to be overwritten with "unauthenticated", hiding a session the check had confirmed).
  it("leaves the session status alone on login failure", async () => {
    const axiosError = Object.assign(new Error("Unauthorized"), {
      isAxiosError: true,
      response: { data: { message: "Invalid email or password" } },
    });
    mockedAuthService.loginRequest.mockRejectedValue(axiosError);
    const store = makeStore();

    const result = await store.dispatch(login({ email: "x@x.com", password: "wrong" }));

    expect(login.rejected.match(result)).toBe(true);
    expect(result.payload).toBe("Invalid email or password");
    expect(store.getState().auth.status).toBe("idle");
    expect(store.getState().auth.currentUser).toBeNull();
    expect(store.getState().auth.submitStatus).toBe("idle");
  });

  it("stores the challenge and stays unauthenticated when MFA is required", async () => {
    mockedAuthService.loginRequest.mockResolvedValue(testMfaRequiredResponse);
    const store = makeStore();

    const result = await store.dispatch(login({ email: "test@example.com", password: "pass1234" }));

    expect(login.fulfilled.match(result)).toBe(true);
    expect(store.getState().auth.status).toBe("unauthenticated");
    expect(store.getState().auth.currentUser).toBeNull();
    expect(store.getState().auth.mfaChallenge).toEqual({ challengeToken: "challenge-token-123" });
  });
});

describe("handleOAuthCallback thunk (MFA gate)", () => {
  it("stores the challenge and stays unauthenticated when MFA is required", async () => {
    mockedAuthService.oauthCallbackRequest.mockResolvedValue(testMfaRequiredResponse);
    const store = makeStore();

    const result = await store.dispatch(handleOAuthCallback({ code: "auth-code-123" }));

    expect(handleOAuthCallback.fulfilled.match(result)).toBe(true);
    expect(store.getState().auth.status).toBe("unauthenticated");
    expect(store.getState().auth.mfaChallenge).toEqual({ challengeToken: "challenge-token-123" });
  });
});

describe("verifyMfa thunk", () => {
  async function storeWithPendingChallenge() {
    mockedAuthService.loginRequest.mockResolvedValue(testMfaRequiredResponse);
    const store = makeStore();
    await store.dispatch(login({ email: "test@example.com", password: "pass1234" }));
    return store;
  }

  it("authenticates and clears the challenge on success", async () => {
    const store = await storeWithPendingChallenge();
    mockedAuthService.mfaVerifyRequest.mockResolvedValue(testAuthResponse);

    const result = await store.dispatch(verifyMfa({ code: "123456" }));

    expect(verifyMfa.fulfilled.match(result)).toBe(true);
    expect(store.getState().auth.status).toBe("authenticated");
    expect(store.getState().auth.currentUser).toEqual(testUser);
    expect(store.getState().auth.mfaChallenge).toBeNull();
    expect(mockedAuthService.mfaVerifyRequest).toHaveBeenCalledWith(
      "challenge-token-123",
      "123456",
    );
  });

  it("retains the challenge and reports the error on a wrong code", async () => {
    const store = await storeWithPendingChallenge();
    const axiosError = Object.assign(new Error("Unauthorized"), {
      isAxiosError: true,
      response: { data: { message: "Invalid code." } },
    });
    mockedAuthService.mfaVerifyRequest.mockRejectedValue(axiosError);

    const result = await store.dispatch(verifyMfa({ code: "000000" }));

    expect(verifyMfa.rejected.match(result)).toBe(true);
    expect(result.payload).toBe("Invalid code.");
    expect(store.getState().auth.status).toBe("unauthenticated");
    // The challenge is retained on failure -- the user can retry until it
    // expires/attempt-caps (design.md D4).
    expect(store.getState().auth.mfaChallenge).toEqual({ challengeToken: "challenge-token-123" });
  });

  it("rejects immediately when there is no pending challenge in state", async () => {
    // Prior tests in this describe block already invoked mfaVerifyRequest —
    // clear its call history so this assertion checks THIS dispatch only.
    mockedAuthService.mfaVerifyRequest.mockClear();
    const store = makeStore();

    const result = await store.dispatch(verifyMfa({ code: "123456" }));

    expect(verifyMfa.rejected.match(result)).toBe(true);
    expect(result.payload).toBe("No pending verification. Please sign in again.");
    expect(mockedAuthService.mfaVerifyRequest).not.toHaveBeenCalled();
  });
});

describe("clearAuth (MFA challenge)", () => {
  it("clears a pending mfaChallenge", () => {
    const action = login.fulfilled(testMfaRequiredResponse, "request-1", {
      email: "test@example.com",
      password: "pass1234",
    });
    const withChallenge = authReducer(undefined, action);
    expect(withChallenge.mfaChallenge).toEqual({ challengeToken: "challenge-token-123" });

    const cleared = authReducer(withChallenge, clearAuth());
    expect(cleared.mfaChallenge).toBeNull();
  });
});

describe("logout thunk", () => {
  it("removes every kept pipeline draft and nothing else from sessionStorage (HEL-1631)", async () => {
    mockedAuthService.logoutRequest.mockResolvedValue(undefined);
    window.sessionStorage.setItem("helio.pipelineDraft.p1", "{}");
    window.sessionStorage.setItem("helio.pipelineDraft.p2", "{}");
    window.sessionStorage.setItem("unrelated", "keep");
    // HEL-1634: the drafts are cleared by the registered session-reset hook that `clearAuth` runs, so this goes
    // through the real store (which wires that listener), the same path the 401 sign-out takes.
    await store.dispatch(logout());
    expect(window.sessionStorage.getItem("helio.pipelineDraft.p1")).toBeNull();
    expect(window.sessionStorage.getItem("helio.pipelineDraft.p2")).toBeNull();
    expect(window.sessionStorage.getItem("unrelated")).toBe("keep");
  });

  it("clears auth state regardless of logoutRequest outcome", async () => {
    mockedAuthService.loginRequest.mockResolvedValue(testAuthResponse);
    mockedAuthService.logoutRequest.mockResolvedValue(undefined);

    const store = makeStore();
    await store.dispatch(login({ email: "test@example.com", password: "pass1234" }));
    expect(store.getState().auth.status).toBe("authenticated");

    await store.dispatch(logout());

    expect(store.getState().auth.status).toBe("unauthenticated");
    expect(store.getState().auth.currentUser).toBeNull();
    // HEL-287: logout no longer reads a token from state or passes one to
    // logoutRequest — the session cookie identifies which session to clear.
    expect(mockedAuthService.logoutRequest).toHaveBeenCalledWith();
  });

  it("still clears auth state even when logoutRequest throws", async () => {
    mockedAuthService.loginRequest.mockResolvedValue(testAuthResponse);
    mockedAuthService.logoutRequest.mockRejectedValue(new Error("network error"));

    const store = makeStore();
    await store.dispatch(login({ email: "test@example.com", password: "pass1234" }));

    await store.dispatch(logout());

    expect(store.getState().auth.status).toBe("unauthenticated");
    expect(store.getState().auth.currentUser).toBeNull();
  });
});
