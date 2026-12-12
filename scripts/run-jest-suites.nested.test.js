// HEL-2086: `npm test` in a nested worktree with NO node_modules of its own. Runs the real wrapper as a child
// process inside a throwaway fixture layout under os.tmpdir():
//   <tmp>/with/node_modules/jest/{package.json,bin/jest.js}   fake jest in an ANCESTOR of the checkout
//   <tmp>/with/wt/scripts/run-jest-suites.cjs                 copy of the real wrapper; no <tmp>/with/wt/node_modules
//   <tmp>/without/wt/scripts/run-jest-suites.cjs              same, but jest resolves nowhere
//   <tmp>/cwd                                                 the child's cwd: a separate dir with no node_modules
// The fake jest records its argv and exits 5, so exit 5 proves it ran and its status stopped the run before the
// frontend suite. The fixture must not sit under any checkout that has jest installed (it would resolve that one).
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const { spawnSync } = require("node:child_process");

const REAL_WRAPPER = path.join(__dirname, "run-jest-suites.cjs");
let tmp;
let argvFile;
let childEnv;

function hasJestAbove(dir) {
  for (let d = dir; ; d = path.dirname(d)) {
    if (fs.existsSync(path.join(d, "node_modules", "jest"))) return d;
    if (path.dirname(d) === d) return null;
  }
}

function installWrapper(base) {
  const scripts = path.join(base, "wt", "scripts");
  fs.mkdirSync(scripts, { recursive: true });
  fs.copyFileSync(REAL_WRAPPER, path.join(scripts, "run-jest-suites.cjs"));
  return path.join(scripts, "run-jest-suites.cjs");
}

function installFakeJest(base) {
  const pkg = path.join(base, "node_modules", "jest");
  fs.mkdirSync(path.join(pkg, "bin"), { recursive: true });
  fs.writeFileSync(
    path.join(pkg, "package.json"),
    JSON.stringify({ name: "jest", version: "0.0.0", exports: { "./bin/jest": "./bin/jest.js" } }),
  );
  fs.writeFileSync(
    path.join(pkg, "bin", "jest.js"),
    `require("node:fs").writeFileSync(process.env.FAKE_JEST_ARGV_FILE, JSON.stringify(process.argv.slice(2)));\nprocess.exit(5);\n`,
  );
}

function run(wrapper, extraEnv) {
  const result = spawnSync(process.execPath, [wrapper], {
    cwd: path.join(tmp, "cwd"),
    env: { ...childEnv, ...extraEnv },
    encoding: "utf8",
  });
  return result;
}

beforeAll(() => {
  const above = hasJestAbove(os.tmpdir());
  if (above) {
    throw new Error(
      `os.tmpdir() (${os.tmpdir()}) sits below ${above}/node_modules/jest; set TMPDIR elsewhere`,
    );
  }
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), "helio-jest-nested-"));
  fs.mkdirSync(path.join(tmp, "cwd"));
  argvFile = path.join(tmp, "argv.json");
  // No NODE_PATH, no shard: the child must find jest by resolution from the wrapper's own location.
  childEnv = { ...process.env, FAKE_JEST_ARGV_FILE: argvFile };
  delete childEnv.NODE_PATH;
  delete childEnv.HELIO_JEST_SHARD;
  installFakeJest(path.join(tmp, "with"));
});

afterAll(() => {
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true });
});

beforeEach(() => {
  fs.rmSync(argvFile, { force: true });
});

describe("run-jest-suites.cjs in a nested checkout with no node_modules of its own", () => {
  it("runs the ancestor's jest with no arguments and stops on its status", () => {
    const wrapper = installWrapper(path.join(tmp, "with"));
    expect(fs.existsSync(path.join(tmp, "with", "wt", "node_modules"))).toBe(false);
    const r = run(wrapper, {});
    expect(r.stderr).not.toMatch(/ENOENT/);
    expect(r.status).toBe(5);
    expect(JSON.parse(fs.readFileSync(argvFile, "utf8"))).toEqual([]);
  });

  it("passes exactly --shard=2/3 to that jest", () => {
    const wrapper = installWrapper(path.join(tmp, "with"));
    const r = run(wrapper, { HELIO_JEST_SHARD: "2/3" });
    expect(r.status).toBe(5);
    expect(JSON.parse(fs.readFileSync(argvFile, "utf8"))).toEqual(["--shard=2/3"]);
  });

  it("exits non-zero naming jest, running nothing, when jest resolves nowhere", () => {
    const wrapper = installWrapper(path.join(tmp, "without"));
    const r = run(wrapper, {});
    expect(r.status).not.toBe(0);
    expect(r.status).not.toBe(5);
    expect(r.stderr).toMatch(/jest/);
    expect(r.stdout).toBe("");
    expect(fs.existsSync(argvFile)).toBe(false);
  });
});
