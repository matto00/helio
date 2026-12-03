/** HEL-1161 -- `HELIO_API_BASE_URL` is validated once, when the configuration loads. */
import { DEFAULT_BASE_URL, loadConfig } from "./config.js";

const PAT = "helio_pat_abc";
const env = (base?: string): Record<string, string | undefined> => ({
  HELIO_PAT: PAT,
  HELIO_API_BASE_URL: base,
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

describe("loadConfig HELIO_API_BASE_URL", () => {
  it.each(USERINFO_CASES)(
    "RED-FIRST rejects userinfo in %j, naming the variable, never echoing it",
    (value) => {
      let message = "";
      try {
        loadConfig(env(value));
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
    expect(loadConfig(env("https://h/a@b")).baseUrl).toBe("https://h/a@b");
  });

  it.each([
    "localhost:8080",
    "helio.test/api",
    "ftp://h",
    "file:///x",
    "https://h/?q=1",
    "https://h/#f",
    "https://h/?",
    "https://h/#",
  ])("RED-FIRST rejects %j, naming the variable", (base) => {
    expect(() => loadConfig(env(base))).toThrow("HELIO_API_BASE_URL");
  });

  it("RED-FIRST never echoes a value carrying userinfo in the message", () => {
    let message = "";
    try {
      loadConfig(env("ftp://user:s3cret@h"));
    } catch (err) {
      message = (err as Error).message;
    }
    expect(message).toContain("HELIO_API_BASE_URL");
    expect(message).not.toContain("s3cret");
  });

  it("RED-FIRST treats a blank value as unset and loads the default", () => {
    expect(loadConfig(env("  ")).baseUrl).toBe("https://api.helioapp.dev");
  });

  it("RED-FIRST loads the production default when unset (HEL-1561)", () => {
    expect(DEFAULT_BASE_URL).toBe("https://api.helioapp.dev");
    expect(loadConfig(env(undefined)).baseUrl).toBe("https://api.helioapp.dev");
  });

  it("GUARD an explicit override still wins over the production default", () => {
    expect(loadConfig(env("http://localhost:8080")).baseUrl).toBe("http://localhost:8080");
  });

  it("RED-FIRST trims surrounding whitespace", () => {
    expect(loadConfig(env("  https://h/helio/  ")).baseUrl).toBe("https://h/helio");
  });

  it.each([
    ["https://h", "https://h"],
    ["https://h/helio", "https://h/helio"],
    ["https://h/helio/", "https://h/helio"],
  ])("GUARD accepts %j as %j", (base, expected) => {
    expect(loadConfig(env(base)).baseUrl).toBe(expected);
  });
});

describe("loadConfig HELIO_API_TIMEOUT_SECONDS (HEL-1163)", () => {
  const withTimeout = (value: string | undefined) => ({
    ...env(undefined),
    HELIO_API_TIMEOUT_SECONDS: value,
  });
  const seconds = (value: string | undefined) =>
    loadConfig(withTimeout(value)).requestTimeoutSeconds;

  it.each([undefined, "", "  "])("defaults to 30 when %j", (value) => {
    expect(seconds(value)).toBe(30);
  });

  it.each([
    ["1", 1],
    ["30", 30],
    ["300", 300],
    [" 45 ", 45],
  ])("accepts %j", (value, expected) => {
    expect(seconds(value)).toBe(expected);
  });

  it.each(["0", "301", "1.5", "-1", "abc", "1e2", "0x10"])(
    "refuses %j, naming the variable",
    (value) => {
      expect(() => loadConfig(withTimeout(value))).toThrow(
        "HELIO_API_TIMEOUT_SECONDS must be an integer from 1 to 300.",
      );
    },
  );
});
