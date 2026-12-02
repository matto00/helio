import { randomBytes } from "node:crypto";
import { loadHttpConfig } from "./httpConfig.js";

const KEY = randomBytes(32).toString("base64");
const base = (): Record<string, string> => ({
  HELIO_MCP_PUBLIC_URL: "https://mcp.example.dev",
  HELIO_APP_URL: "https://app.example.dev",
  HELIO_API_BASE_URL: "https://api.example.dev/",
  HELIO_MCP_TOKEN_KEY: KEY,
});

const USERINFO_CASES: ReadonlyArray<readonly [string]> = [
  ["https://ops@h"],
  ["https://ops:pw@h"],
  ["https://ops:p%40ss@h"],
  ["https://:pw@h"],
  ["https://@h"],
  ["https://:@h"],
  ["http:@h"],
  ["HTTPS://@h"],
  ["https:///ops:pw@h"],
  // An empty `@` split by a tab/newline the URL parser strips (HEL-1935).
  ["https:/\t/@h"],
  ["https:\t//@h"],
  ["https:/\n/@h"],
  ["https:\r//@h"],
  ["https:/\r\n/@h"],
  ["https:\\\t\\@h"],
  // GUARD: already refused on main (leading/trailing C0 control survive the JS trim).
  ["\u0001https://@h"],
  ["https://@h\u0001"],
];
// Needles that cannot occur in the fixed message (which contains "password", so not "ss" or "p").
const USERINFO_NEEDLES = ["ops", "pw", "p%40ss", "p@ss"];

describe("loadHttpConfig", () => {
  it.each(USERINFO_CASES)(
    "RED-FIRST rejects userinfo in %j, naming the variable, never echoing it",
    (value) => {
      let message = "";
      try {
        loadHttpConfig({ ...base(), HELIO_API_BASE_URL: value });
      } catch (err) {
        message = (err as Error).message;
      }
      expect(message).toContain("HELIO_API_BASE_URL");
      expect(message).toContain("userinfo");
      for (const needle of USERINFO_NEEDLES) expect(message).not.toContain(needle);
      expect(message).not.toContain(value);
    },
  );

  it("GUARD accepts an @ in the path (not userinfo)", () => {
    expect(loadHttpConfig({ ...base(), HELIO_API_BASE_URL: "https://h/a@b" }).apiBaseUrl).toBe(
      "https://h/a@b",
    );
  });

  it.each(["localhost:8080", "ftp://h", "https://h/?q=1", "https://h/#f", "https://h/?"])(
    "RED-FIRST rejects HELIO_API_BASE_URL %j, naming the variable",
    (value) => {
      expect(() => loadHttpConfig({ ...base(), HELIO_API_BASE_URL: value })).toThrow(
        "HELIO_API_BASE_URL",
      );
    },
  );

  it("GUARD rejects a base with no scheme (helio.test/api)", () => {
    expect(() => loadHttpConfig({ ...base(), HELIO_API_BASE_URL: "helio.test/api" })).toThrow(
      "HELIO_API_BASE_URL",
    );
  });

  it("GUARD keeps a path prefix and strips trailing slashes", () => {
    expect(loadHttpConfig({ ...base(), HELIO_API_BASE_URL: "https://h/helio/" }).apiBaseUrl).toBe(
      "https://h/helio",
    );
  });

  it("loads defaults", () => {
    const c = loadHttpConfig(base());
    expect(c.resourceUrl.href).toBe("https://mcp.example.dev/mcp");
    expect(c.apiBaseUrl).toBe("https://api.example.dev");
    expect(c.port).toBe(8080);
    expect(c.livenessTtlSeconds).toBe(300);
    expect(c.largeBodySlots).toBeGreaterThanOrEqual(1);
    expect(c.allowedRedirectHosts).toBeUndefined();
  });

  it.each(["HELIO_MCP_PUBLIC_URL", "HELIO_APP_URL", "HELIO_API_BASE_URL", "HELIO_MCP_TOKEN_KEY"])(
    "names %s when missing",
    (name) => {
      const env = base();
      delete env[name];
      expect(() => loadHttpConfig(env)).toThrow(name);
    },
  );

  it("rejects a public URL with a path, and a non-https app URL", () => {
    expect(() => loadHttpConfig({ ...base(), HELIO_MCP_PUBLIC_URL: "https://x.dev/mcp" })).toThrow(
      "HELIO_MCP_PUBLIC_URL",
    );
    expect(() => loadHttpConfig({ ...base(), HELIO_APP_URL: "https://x.dev/app" })).toThrow(
      "HELIO_APP_URL",
    );
    expect(() => loadHttpConfig({ ...base(), HELIO_APP_URL: "http://evil.dev" })).toThrow(
      "HELIO_APP_URL",
    );
    expect(
      loadHttpConfig({ ...base(), HELIO_APP_URL: "http://localhost:5173" }).appUrl.origin,
    ).toBe("http://localhost:5173");
  });

  it("rejects a wrong-length key without echoing it", () => {
    const bad = randomBytes(16).toString("base64");
    try {
      loadHttpConfig({ ...base(), HELIO_MCP_TOKEN_KEY: bad });
      throw new Error("expected throw");
    } catch (e) {
      expect((e as Error).message).toContain("HELIO_MCP_TOKEN_KEY");
      expect((e as Error).message).not.toContain(bad);
    }
    expect(() => loadHttpConfig({ ...base(), HELIO_MCP_TOKEN_KEY_PREVIOUS: "AAAA" })).toThrow(
      "HELIO_MCP_TOKEN_KEY_PREVIOUS",
    );
  });

  it("validates ranges", () => {
    for (const v of ["0", "3601", "abc", "1.5"]) {
      expect(() => loadHttpConfig({ ...base(), HELIO_MCP_LIVENESS_TTL_SECONDS: v })).toThrow(
        "HELIO_MCP_LIVENESS_TTL_SECONDS",
      );
    }
    expect(
      loadHttpConfig({ ...base(), HELIO_MCP_LIVENESS_TTL_SECONDS: "1" }).livenessTtlSeconds,
    ).toBe(1);
    expect(() => loadHttpConfig({ ...base(), HELIO_MCP_LARGE_BODY_SLOTS: "0" })).toThrow(
      "HELIO_MCP_LARGE_BODY_SLOTS",
    );
    expect(() => loadHttpConfig({ ...base(), PORT: "99999" })).toThrow("PORT");
  });

  it("parses the redirect host allow-list and previous key", () => {
    const c = loadHttpConfig({
      ...base(),
      HELIO_MCP_ALLOWED_REDIRECT_HOSTS: " Claude.ai, claude.com ,",
      HELIO_MCP_TOKEN_KEY_PREVIOUS: randomBytes(32).toString("base64"),
    });
    expect([...(c.allowedRedirectHosts ?? [])]).toEqual(["claude.ai", "claude.com"]);
    expect(c.keys.previous).toBeDefined();
  });

  describe("HELIO_API_TIMEOUT_SECONDS (HEL-1163)", () => {
    const seconds = (value: string | undefined) =>
      loadHttpConfig({ ...base(), HELIO_API_TIMEOUT_SECONDS: value }).apiTimeoutSeconds;

    it.each([undefined, "", "  "])("defaults to 30 when %j", (value) => {
      expect(seconds(value)).toBe(30);
    });

    it.each([
      ["1", 1],
      ["300", 300],
      ["45", 45],
    ])("accepts %j", (value, expected) => {
      expect(seconds(value)).toBe(expected);
    });

    it.each(["0", "301", "1.5", "-1", "abc"])("refuses %j, naming the variable", (value) => {
      expect(() => loadHttpConfig({ ...base(), HELIO_API_TIMEOUT_SECONDS: value })).toThrow(
        "HELIO_API_TIMEOUT_SECONDS must be an integer from 1 to 300.",
      );
    });
  });
});
