// HEL-2302: Jest compiles without judging types, so the separate type checks are the only ones. Every tracked
// TypeScript file must be in one of them, and the commit hook and CI must keep running all of them.
const { execFileSync } = require("child_process");
const fs = require("fs");
const path = require("path");
const yaml = require("js-yaml");
const ts = require("typescript");

const ROOT = path.join(__dirname, "..");
const CONFIGS = [
  "frontend/tsconfig.json",
  "helio-mcp/tsconfig.typecheck.json",
  "e2e/tsconfig.json",
];
const CHECKS = ["typecheck", "check:e2e-types", "check:helio-mcp-types"];

const read = (file) => fs.readFileSync(path.join(ROOT, file), "utf8");

/** What `tsc -p <file>` reads: its file list and options, with no program built. */
function parseConfig(file) {
  const { config, error } = ts.readConfigFile(path.join(ROOT, file), ts.sys.readFile);
  if (error) throw new Error(ts.flattenDiagnosticMessageText(error.messageText, "\n"));
  const parsed = ts.parseJsonConfigFileContent(config, ts.sys, path.join(ROOT, path.dirname(file)));
  return {
    options: parsed.options,
    files: parsed.fileNames.map((name) => path.relative(ROOT, name).split(path.sep).join("/")),
  };
}

describe("type check coverage", () => {
  const configs = CONFIGS.map((file) => ({ file, ...parseConfig(file) }));

  it("has every tracked TypeScript file in one of the type checks", () => {
    const tracked = execFileSync("git", ["ls-files", "-z", "--", "*.ts", "*.tsx"], {
      cwd: ROOT,
      encoding: "utf8",
      maxBuffer: 64 * 1024 * 1024,
    })
      .split("\0")
      .filter((file) => file !== "" && !file.startsWith("openspec/"));
    // A listing of only part of the repository would pass the check below.
    expect(tracked).toEqual(
      expect.arrayContaining([
        "frontend/src/store/store.ts",
        "helio-mcp/src/server.ts",
        "e2e/support/rateWindowReset.ts",
        "scripts/lib/rateWindowReset.spec.ts",
      ]),
    );
    for (const config of configs) expect(config.files).not.toHaveLength(0);

    const covered = new Set(configs.flatMap((config) => config.files));
    expect(tracked.filter((file) => !covered.has(file))).toEqual([]);
  });

  it.each(CONFIGS)("%s refuses code that can't be compiled file by file", (file) => {
    expect(configs.find((config) => config.file === file).options.isolatedModules).toBe(true);
  });

  it("keeps the three npm scripts on those configs", () => {
    const script = (manifest, name) => JSON.parse(read(manifest)).scripts[name];

    expect(script("package.json", "typecheck")).toBe("npm --prefix frontend run typecheck");
    expect(script("frontend/package.json", "typecheck")).toBe("tsc --noEmit");
    expect(script("package.json", "check:e2e-types")).toBe("tsc --noEmit -p e2e/tsconfig.json");
    expect(script("package.json", "check:helio-mcp-types")).toBe(
      "npm --prefix helio-mcp run typecheck",
    );
    expect(script("helio-mcp/package.json", "typecheck")).toBe(
      "tsc --noEmit -p tsconfig.typecheck.json",
    );
  });

  it.each(CHECKS)("runs %s in the commit hook and in CI's frontend job", (name) => {
    const hook = read(".husky/pre-commit")
      .split("\n")
      .map((line) => line.trim());
    const steps = yaml.load(read(".github/workflows/ci.yml")).jobs.frontend.steps;
    const step = steps.find((candidate) => candidate.run === `npm run ${name}`);

    expect(hook).toContain(`npm run ${name}`);
    expect(step).toBeDefined();
    expect(step).not.toHaveProperty("if");
    expect(step).not.toHaveProperty("continue-on-error");
  });
});
