import { httpClient, setupAuthInterceptor } from "./httpClient";

interface InterceptorManager {
  handlers: { rejected: (err: unknown) => Promise<never> }[];
}

// HEL-1857: an older backend answers a signed-out POST /api/auth/google/start with 401 (measured through the full
// ApiRoutes tree). The web client falls back to the legacy redirect; the global 401 handler must not race it with a
// sign-out and an SPA navigation to /login.
describe("setupAuthInterceptor and the Google start request", () => {
  const dispatch = jest.fn();
  const navigate = jest.fn();

  beforeEach(() => {
    dispatch.mockClear();
    navigate.mockClear();
    (httpClient.interceptors.response as unknown as InterceptorManager).handlers = [];
    setupAuthInterceptor(dispatch, navigate);
  });

  function lastRejected() {
    const mgr = httpClient.interceptors.response as unknown as InterceptorManager;
    return mgr.handlers[mgr.handlers.length - 1].rejected;
  }

  function error401(url: string) {
    return Object.assign(new Error("Unauthorized"), {
      isAxiosError: true,
      response: { status: 401 },
      config: { url },
    });
  }

  it("neither clears auth nor navigates to /login on a 401 from /api/auth/google/start", async () => {
    await expect(lastRejected()(error401("/api/auth/google/start"))).rejects.toThrow(
      "Unauthorized",
    );
    expect(dispatch).not.toHaveBeenCalled();
    expect(navigate).not.toHaveBeenCalled();
  });

  it("still handles a 401 from another route", async () => {
    await expect(lastRejected()(error401("/api/dashboards"))).rejects.toThrow("Unauthorized");
    expect(dispatch).toHaveBeenCalledWith({ type: "auth/clearAuth" });
    expect(navigate).toHaveBeenCalledWith("/login");
  });
});
