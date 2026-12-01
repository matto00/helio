/** HEL-1161 -- `buildRequestUrl`, the one place a base URL and a request path are joined. */
import {
  buildRequestUrl,
  HelioRequestUrlError,
  maskUrlUserinfo,
  scrubUrlUserinfo,
  stripTrailingSlashes,
} from "./requestUrl.js";

describe("buildRequestUrl", () => {
  it("RED-FIRST keeps the base path prefix, with or without a trailing slash", () => {
    expect(buildRequestUrl("https://h/helio", "/api/x")).toBe("https://h/helio/api/x");
    expect(buildRequestUrl("https://h/helio/", "/api/x")).toBe("https://h/helio/api/x");
    expect(buildRequestUrl("https://h", "/api/x")).toBe("https://h/api/x");
    expect(buildRequestUrl("https://h/", "/api/x")).toBe("https://h/api/x");
  });

  it("RED-FIRST sets query parameters and skips undefined ones", () => {
    expect(buildRequestUrl("https://h/helio", "/api/x", { a: 1, b: undefined, c: "z" })).toBe(
      "https://h/helio/api/x?a=1&c=z",
    );
  });

  it.each([
    "/api/../../tokens",
    "/../x",
    "/%2e%2e/x",
    "/.%2e/x",
    "/../helio2/x",
    "//evil.example/x",
    "/https://evil.example/x",
    "/\\evil.example/x",
    "/\t/evil.example/x",
    "/api/x y",
    "/api/x\u0000",
  ])("RED-FIRST refuses %j under base https://h/helio", (path) => {
    expect(() => buildRequestUrl("https://h/helio", path)).toThrow(HelioRequestUrlError);
  });

  it.each([
    "localhost:8080",
    "helio.test/api",
    "ftp://h",
    "file:///x",
    "https://h/?q=1",
    "https://h/#f",
    "https://h/?",
    "",
  ])("RED-FIRST refuses base %j with a typed error", (base) => {
    expect(() => buildRequestUrl(base, "/api/x")).toThrow(HelioRequestUrlError);
  });
});

describe("stripTrailingSlashes (HEL-1161 cycle 2, CodeQL js/polynomial-redos)", () => {
  it.each([
    ["", ""],
    ["/", ""],
    ["////", ""],
    ["https://h", "https://h"],
    ["https://h/", "https://h"],
    ["https://h/helio///", "https://h/helio"],
    ["a/b/c", "a/b/c"],
  ])("RED-FIRST strips trailing slashes only: %j -> %j", (input, expected) => {
    expect(stripTrailingSlashes(input)).toBe(expected);
  });

  it("GUARD buildRequestUrl gives one URL for 0, 1 and several trailing slashes", () => {
    const urls = ["https://h/helio", "https://h/helio/", "https://h/helio///"].map((b) =>
      buildRequestUrl(b, "/api/x"),
    );
    expect(new Set(urls)).toEqual(new Set(["https://h/helio/api/x"]));
  });

  // GUARD: fails on the old regex form. Measured 2026-12-01 (HEL-1904): with `s.replace(/\/+$/, "")` in
  // `stripTrailingSlashes` this test failed at 9815 ms against the 2000 ms bound; the linear loop
  // passes in milliseconds. The bound is generous to avoid flaking.
  it("GUARD handles a 100,000-slash base without pathological time", () => {
    const start = Date.now();
    const base = `https://h${"/".repeat(100_000)}x`;
    expect(() => buildRequestUrl(base, "/api/x")).not.toThrow();
    expect(stripTrailingSlashes("/".repeat(100_000) + "x")).toHaveLength(100_001);
    expect(Date.now() - start).toBeLessThan(2000);
  });
});

describe("maskUrlUserinfo and scrubUrlUserinfo (HEL-1904)", () => {
  it.each([
    ["https://ops@h.test/x", "https://***@h.test/x"],
    ["https://:pw@h.test/x", "https://***@h.test/x"],
    ["https://ops:pw@h.test/x", "https://***@h.test/x"],
    ["https://ops:p%40ss@h.test/x", "https://***@h.test/x"],
    ["https://ops:p@ss@h.test/x", "https://***@h.test/x"],
    ["https:ops:pw@h.test/helio", "https://***@h.test/helio"],
    ["https:/ops:pw@h.test/helio", "https://***@h.test/helio"],
    ["https:\\ops:pw@h.test/helio", "https://***@h.test/helio"],
    ["https:///ops:pw@h.test/helio", "https://***@h.test/helio"],
    ["https://ops:pw@[::1]:8443/helio", "https://***@[::1]:8443/helio"],
    ["http://ops:pw@h.test:8080/a/b?q=1#f", "http://***@h.test:8080/a/b?q=1#f"],
  ])("GUARD masks %j", (raw, masked) => {
    expect(maskUrlUserinfo(raw)).toBe(masked);
  });

  it.each([
    "http://localhost:8080",
    "https://h.test/helio/",
    "/api/dashboards/abc@x",
    "not a url",
    "",
  ])("GUARD returns %j verbatim", (raw) => {
    expect(maskUrlUserinfo(raw)).toBe(raw);
  });

  it("GUARD is idempotent on an already masked URL", () => {
    const once = maskUrlUserinfo("https://ops:pw@h.test/x");
    expect(maskUrlUserinfo(once)).toBe(once);
    expect(scrubUrlUserinfo(`at ${once}`, once)).toBe(`at ${once}`);
  });

  it("GUARD scrub replaces user:pw@, user@ and :pw@ text, never a bare username", () => {
    expect(scrubUrlUserinfo("a ops:pw@h b ops:pw@h", "https://ops:pw@h.test/")).toBe(
      "a ***@h b ***@h",
    );
    expect(scrubUrlUserinfo("ops@h and ops alone", "https://ops@h.test/")).toBe(
      "***@h and ops alone",
    );
    expect(scrubUrlUserinfo("x :pw@h", "https://:pw@h.test/")).toBe("x ***@h");
  });

  it("GUARD scrub is a no-op for a relative path or a URL without userinfo", () => {
    expect(scrubUrlUserinfo("ops:pw@h", "/api/dashboards/abc@x")).toBe("ops:pw@h");
    expect(scrubUrlUserinfo("ops:pw@h", "https://h.test/x")).toBe("ops:pw@h");
  });
});
