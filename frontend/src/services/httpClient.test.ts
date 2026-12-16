import { httpClient, setupAuthInterceptor } from "./httpClient";

interface InterceptorEntry {
  rejected: (err: unknown) => Promise<never>;
}

interface InterceptorManager {
  handlers: InterceptorEntry[];
}

function getLastInterceptor(): InterceptorEntry {
  const mgr = httpClient.interceptors.response as unknown as InterceptorManager;
  return mgr.handlers[mgr.handlers.length - 1];
}

describe("httpClient defaults (HEL-287 CodeQL #8 / CSRF)", () => {
  it("sends credentials (the httpOnly session cookie) with every request", () => {
    expect(httpClient.defaults.withCredentials).toBe(true);
  });

  it("sets the CSRF header by default on every request", () => {
    expect(httpClient.defaults.headers["X-Helio-Requested-With"]).toBe("1");
  });
});

describe("setupAuthInterceptor", () => {
  const mockDispatch = jest.fn();
  const mockNavigate = jest.fn();

  beforeEach(() => {
    mockDispatch.mockClear();
    mockNavigate.mockClear();
    // Clear all response interceptors before each test
    const mgr = httpClient.interceptors.response as unknown as InterceptorManager;
    mgr.handlers = [];
    setupAuthInterceptor(mockDispatch, mockNavigate);
  });

  it("dispatches clearAuth and navigates to /login on a 401 response", async () => {
    const error = Object.assign(new Error("Unauthorized"), {
      isAxiosError: true,
      response: { status: 401 },
      config: { url: "/api/dashboards" },
    });

    await expect(getLastInterceptor().rejected(error)).rejects.toThrow("Unauthorized");

    expect(mockDispatch).toHaveBeenCalledWith({ type: "auth/clearAuth" });
    expect(mockNavigate).toHaveBeenCalledWith("/login");
  });

  it("does NOT navigate to /login when the failing request is GET /api/auth/me", async () => {
    const error = Object.assign(new Error("Unauthorized"), {
      isAxiosError: true,
      response: { status: 401 },
      config: { url: "/api/auth/me" },
    });

    await expect(getLastInterceptor().rejected(error)).rejects.toThrow("Unauthorized");

    expect(mockNavigate).not.toHaveBeenCalled();
  });

  // HEL-1577: a wrong password is a 401 on POST /api/auth/login too; it is not an ended session, so the form shows it
  // inline instead of a sign-out plus a navigation that would wipe it.
  it("neither clears auth nor navigates on a 401 from /api/auth/login (a wrong password)", async () => {
    const error = Object.assign(new Error("Unauthorized"), {
      isAxiosError: true,
      response: { status: 401 },
      config: { url: "/api/auth/login" },
    });

    await expect(getLastInterceptor().rejected(error)).rejects.toThrow("Unauthorized");

    expect(mockDispatch).not.toHaveBeenCalled();
    expect(mockNavigate).not.toHaveBeenCalled();
  });

  it("still clears auth and navigates on a 401 from a path that merely resembles an auth path", async () => {
    const error = Object.assign(new Error("Unauthorized"), {
      isAxiosError: true,
      response: { status: 401 },
      config: { url: "/api/auth/preferences" },
    });

    await expect(getLastInterceptor().rejected(error)).rejects.toThrow("Unauthorized");

    expect(mockDispatch).toHaveBeenCalledWith({ type: "auth/clearAuth" });
    expect(mockNavigate).toHaveBeenCalledWith("/login");
  });

  // HEL-702: a wrong TOTP/backup code also returns 401 on `/api/auth/mfa/*`
  // (`ServiceError.Unauthorized`), but it's a credential-proof failure, not
  // "your session is invalid" -- a hard navigate here would blow away the
  // on-page inline error (design.md D7) before MfaVerifyPage/
  // MfaSecuritySection can render it.
  it("does NOT navigate to /login when the failing request is a wrong MFA code", async () => {
    const error = Object.assign(new Error("Unauthorized"), {
      isAxiosError: true,
      response: { status: 401 },
      config: { url: "/api/auth/mfa/verify" },
    });

    await expect(getLastInterceptor().rejected(error)).rejects.toThrow("Unauthorized");

    expect(mockDispatch).not.toHaveBeenCalled();
    expect(mockNavigate).not.toHaveBeenCalled();
  });

  it("passes through non-401 errors without dispatching or navigating", async () => {
    const error = Object.assign(new Error("Internal Server Error"), {
      isAxiosError: true,
      response: { status: 500 },
      config: { url: "/api/dashboards" },
    });

    await expect(getLastInterceptor().rejected(error)).rejects.toThrow("Internal Server Error");

    expect(mockDispatch).not.toHaveBeenCalled();
    expect(mockNavigate).not.toHaveBeenCalled();
  });
});
