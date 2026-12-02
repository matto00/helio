/**
 * HEL-1904/HEL-1917 -- a base URL with userinfo is refused at startup (no targeting line, nothing
 * echoed); the stdio startup line (`helio-mcp: targeting <url>`) never prints a username or password. Proven in a real Node child running `src/index.ts` (stdin closed, bounded timeout).
 */
import { spawnSync } from "node:child_process";
import path from "node:path";

const packageRoot = path.resolve(__dirname, "..");
const PAT = "helio_pat_dummyvalue0123456789";

function startup(baseUrl: string): { stderr: string; status: number | null } {
  const result = spawnSync(process.execPath, ["--import", "tsx", path.join("src", "index.ts")], {
    cwd: packageRoot,
    encoding: "utf8",
    timeout: 30_000,
    input: "",
    env: {
      PATH: process.env.PATH ?? "",
      HELIO_API_BASE_URL: baseUrl,
      HELIO_PAT: PAT,
    },
  });
  return { stderr: result.stderr, status: result.status };
}

function startupStderr(baseUrl: string): string {
  return startup(baseUrl).stderr;
}

function targetingLine(stderr: string): string {
  return stderr.split("\n").find((l) => l.startsWith("helio-mcp: targeting ")) ?? "<no line>";
}

describe("startup line (HEL-1904)", () => {
  it.each([
    "https://ops:s3cretPW@h.test:8443/helio",
    "https://ops:p@ss|w;rd@H.Test:8443/helio",
    "https:///ops:pw0rdX@h.test/helio",
    "https://@h.test/helio",
  ])(
    "refuses to start for a base URL with userinfo %s, printing none of it",
    (base) => {
      const { stderr, status } = startup(base);
      expect(status).not.toBe(0);
      expect(stderr).toContain("HELIO_API_BASE_URL");
      expect(stderr).not.toContain("helio-mcp: targeting");
      for (const needle of [
        "s3cretPW",
        "p@ss|w;rd",
        "ss|w;rd",
        "p%40ss%7Cw%3Brd",
        "pw0rdX",
        "ops",
        PAT,
      ]) {
        expect(stderr).not.toContain(needle);
      }
    },
    60_000,
  );

  it("prints a URL without userinfo exactly as loaded (trailing slashes already stripped)", () => {
    expect(targetingLine(startupStderr("http://localhost:8080/"))).toBe(
      "helio-mcp: targeting http://localhost:8080",
    );
  }, 60_000);
});
