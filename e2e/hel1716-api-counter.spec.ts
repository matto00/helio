import { expect, test } from "@playwright/test";

import { ApiRequestCounter, type RequestLike } from "./support/apiRequestCounter";

// HEL-1716: the counter charges the password-reset availability call only when it carried the session cookie. No browser or
// server is involved: the request is a stand-in with the same async `allHeaders()` Playwright's real requests have.

const AVAILABILITY = "http://localhost:7148/api/auth/password-reset/availability";

function request(url: string, cookie?: string, method = "GET"): RequestLike {
  return {
    method: () => method,
    url: () => url,
    allHeaders: async () => {
      await new Promise((resolve) => setTimeout(resolve, 20));
      const headers: Record<string, string> = {};
      if (cookie !== undefined) headers.cookie = cookie;
      return headers;
    },
  };
}

test.describe("api request counter, availability call", () => {
  test("without a session cookie it is recorded but not charged", async () => {
    const counter = new ApiRequestCounter();
    counter.recordRequest(request(AVAILABILITY));
    counter.recordRequest(request(AVAILABILITY, "theme=dark; other=1"));
    await counter.settle();
    const r = counter.report();
    expect(r.total).toBe(0);
    expect(r.uncharged).toBe(2);
  });

  test("signed in, with the session cookie, it is charged like any other request", async () => {
    const counter = new ApiRequestCounter();
    counter.recordRequest(request(AVAILABILITY, "theme=dark; helio_session=abc"));
    counter.recordRequest(request(AVAILABILITY, "helio_session=abc"));
    await counter.settle();
    const r = counter.report();
    expect(r.total).toBe(2);
    expect(r.uncharged).toBe(0);
  });

  test("every other request keeps its class, cookie or not, and a cookie-less look-alike path is not exempt", async () => {
    const counter = new ApiRequestCounter();
    counter.recordRequest(request("http://localhost:7148/api/auth/me"));
    counter.recordRequest(request("http://localhost:7148/api/auth/login", undefined, "POST"));
    counter.recordRequest(request(`${AVAILABILITY}/other`));
    await counter.settle();
    expect(counter.report().total).toBe(3);
  });

  test("reading the report before the cookie is read is refused, not miscounted", async () => {
    const counter = new ApiRequestCounter();
    counter.recordRequest(request(AVAILABILITY));
    expect(() => counter.report()).toThrow(/settle/);
    await counter.settle();
    expect(counter.report().uncharged).toBe(1);
  });

  test("the log line states the uncharged number", async () => {
    const counter = new ApiRequestCounter();
    counter.recordRequest(request(AVAILABILITY));
    await counter.settle();
    expect(counter.describe()).toContain("1 uncharged");
  });
});
