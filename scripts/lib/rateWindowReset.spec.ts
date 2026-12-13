// HEL-2093: the 404 fallback of e2e/support/rateWindowReset.ts, run against a fake page (no browser, no backend).
// A local lane whose backend has no test hook must WAIT the rate window out; under CI the same 404 must throw.
import type { Page } from "@playwright/test";
import { RATE_WINDOW_WAIT_MS, resetRateWindow } from "../../e2e/support/rateWindowReset";

jest.mock("../../e2e/support/auth", () => ({ CSRF_HEADER: "X-Helio-Requested-With" }));

function fakePage(status: number, body = "") {
  const post = jest.fn().mockResolvedValue({ status: () => status, text: async () => body });
  const waitForTimeout = jest.fn().mockResolvedValue(undefined);
  return { page: { request: { post }, waitForTimeout } as unknown as Page, post, waitForTimeout };
}

describe("resetRateWindow", () => {
  const savedCi = process.env.CI;
  afterEach(() => {
    if (savedCi === undefined) delete process.env.CI;
    else process.env.CI = savedCi;
  });

  it("returns without waiting on 204 and sends the CSRF header", async () => {
    delete process.env.CI;
    const { page, post, waitForTimeout } = fakePage(204);
    await resetRateWindow(page);
    expect(post).toHaveBeenCalledWith("/api/test-hooks/rate-limit/reset", {
      headers: { "X-Helio-Requested-With": "1" },
    });
    expect(waitForTimeout).not.toHaveBeenCalled();
  });

  it("waits the whole window on 404 when CI is unset (backend without the hook)", async () => {
    delete process.env.CI;
    const { page, waitForTimeout } = fakePage(404);
    await expect(resetRateWindow(page)).resolves.toBeUndefined();
    expect(waitForTimeout).toHaveBeenCalledTimes(1);
    expect(waitForTimeout).toHaveBeenCalledWith(RATE_WINDOW_WAIT_MS);
  });

  it("throws on 404 under CI and does not wait", async () => {
    process.env.CI = "true";
    const { page, waitForTimeout } = fakePage(404);
    await expect(resetRateWindow(page)).rejects.toThrow(/HELIO_E2E_TEST_HOOKS=true/);
    expect(waitForTimeout).not.toHaveBeenCalled();
  });

  it("throws on any other status, with CI unset too", async () => {
    delete process.env.CI;
    const { page, waitForTimeout } = fakePage(403, "nope");
    await expect(resetRateWindow(page)).rejects.toThrow(/answered 403: nope/);
    expect(waitForTimeout).not.toHaveBeenCalled();
  });
});
