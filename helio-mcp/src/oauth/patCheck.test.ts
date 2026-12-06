/** HEL-1161 -- checkPat builds its URL with the shared builder (prefix kept, bad base refused).
 *  HEL-1858 -- it probes the read-only `GET /api/auth/me`, never a `/api/tokens` route. */
import { checkPat } from "./patCheck.js";

function stubFetch(status: number) {
  return jest
    .spyOn(globalThis, "fetch")
    .mockImplementation(() => Promise.resolve(new Response(null, { status })));
}

describe("checkPat request URL", () => {
  afterEach(() => jest.restoreAllMocks());

  // RED-FIRST: main concatenates, producing `https://h/helio//api/auth/me` for a trailing-slash base.
  it("RED-FIRST a trailing-slash prefixed base requests https://h/helio/api/auth/me", async () => {
    const spy = stubFetch(200);
    await expect(checkPat("https://h/helio/", "pat")).resolves.toBe("live");
    expect(String(spy.mock.calls[0]?.[0])).toBe("https://h/helio/api/auth/me");
  });

  it("GUARD a prefixed base without a trailing slash keeps its prefix", async () => {
    const spy = stubFetch(200);
    await checkPat("https://h/helio", "pat");
    expect(String(spy.mock.calls[0]?.[0])).toBe("https://h/helio/api/auth/me");
  });

  // RED-FIRST: main calls fetch with `localhost:8080/api/tokens`.
  it("RED-FIRST a base that is not an absolute URL is unknown and sends nothing", async () => {
    const spy = jest.spyOn(globalThis, "fetch").mockRejectedValue(new Error("must not be called"));
    await expect(checkPat("localhost:8080", "pat")).resolves.toBe("unknown");
    expect(spy).not.toHaveBeenCalled();
  });
});

describe("checkPat liveness probe (HEL-1858)", () => {
  afterEach(() => jest.restoreAllMocks());

  it("RED-FIRST probes GET /api/auth/me and never a /api/tokens path", async () => {
    const spy = stubFetch(200);
    await checkPat("https://h", "pat");
    expect(spy).toHaveBeenCalledTimes(1);
    const url = String(spy.mock.calls[0]?.[0]);
    expect(new URL(url).pathname).toBe("/api/auth/me");
    expect(url).not.toContain("/api/tokens");
    expect(spy.mock.calls[0]?.[1]).toMatchObject({ method: "GET" });
  });

  it.each([
    [200, "live"],
    [401, "rejected"],
    [403, "refused"],
    [404, "refused"],
    [429, "unknown"],
    [500, "unknown"],
    [503, "unknown"],
  ])("GUARD status %i maps to %s", async (status, expected) => {
    stubFetch(status);
    await expect(checkPat("https://h", "pat")).resolves.toBe(expected);
  });

  it("GUARD a network error is unknown", async () => {
    jest.spyOn(globalThis, "fetch").mockRejectedValue(new Error("boom"));
    await expect(checkPat("https://h", "pat")).resolves.toBe("unknown");
  });
});
