/** HEL-1960 -- the README is the npmjs.com page, so a link that leaves the package must be an absolute GitHub URL. */
import fs from "node:fs";
import path from "node:path";

const PKG_DIR = path.resolve(__dirname, "..");
const REPO_ROOT = path.resolve(PKG_DIR, "..");
const GITHUB_RE = /^https:\/\/github\.com\/matto00\/helio\/(?:blob|tree)\/main\/(.+)$/;

/** Every inline `](target)` and `[ref]: target` link target in the markdown. */
function linkTargets(markdown: string): string[] {
  const targets: string[] = [];
  for (const m of markdown.matchAll(/\]\(\s*<?([^)\s>]+)/g)) targets.push(m[1] ?? "");
  for (const m of markdown.matchAll(/^\s*\[[^\]]+\]:\s*<?(\S+?)>?\s*$/gm)) targets.push(m[1] ?? "");
  return targets;
}

/** Why a target is not acceptable on the npm page, or null when it is. */
function linkProblem(target: string): string | null {
  if (target.startsWith("#")) return null;
  if (/^[a-z][a-z0-9+.-]*:/i.test(target)) {
    const m = GITHUB_RE.exec(target);
    if (!m) return null;
    const rel = decodeURIComponent((m[1] ?? "").split("#")[0]!.split("?")[0]!).replace(/\/$/, "");
    return fs.existsSync(path.join(REPO_ROOT, rel)) ? null : `${target}: ${rel} does not exist`;
  }
  const resolved = path.resolve(PKG_DIR, target.split("#")[0] ?? "");
  const inside = resolved === PKG_DIR || resolved.startsWith(PKG_DIR + path.sep);
  return inside ? null : `${target}: relative link leaves helio-mcp/`;
}

describe("helio-mcp README links", () => {
  it("has no relative link that leaves the package and no absolute link to a missing file", () => {
    const readme = fs.readFileSync(path.join(PKG_DIR, "README.md"), "utf8");
    const problems = linkTargets(readme).flatMap((t) => linkProblem(t) ?? []);
    expect(problems).toEqual([]);
  });

  it("flags the two failure shapes", () => {
    expect(linkProblem("../docs/helio-mcp-npm.md")).toMatch(/leaves helio-mcp/);
    expect(
      linkProblem("https://github.com/matto00/helio/blob/main/docs/does-not-exist.md"),
    ).toMatch(/does not exist/);
    expect(
      linkProblem("https://github.com/matto00/helio/blob/main/docs/helio-mcp-npm.md"),
    ).toBeNull();
    expect(linkProblem("#tools")).toBeNull();
  });
});
