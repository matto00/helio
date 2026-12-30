const { localJestCaps } = require("./scripts/lib/jest-local-caps.cjs");
const { timingReporters } = require("./scripts/lib/jest-timing-capture.cjs");

module.exports = {
  preset: "ts-jest",
  testEnvironment: "node",
  testMatch: ["**/?(*.)+(spec|test).[tj]s?(x)"],
  testPathIgnorePatterns: [
    "/node_modules/",
    "<rootDir>/openspec/",
    "/.cursor/",
    "<rootDir>/frontend/",
    "<rootDir>/e2e/",
    "/helio-mcp/dist/",
    // Concertino delivery worktrees live under `.claude/worktrees/`. Each is a
    // full checkout, so without this the root suite (run from the MAIN
    // checkout) runs every in-flight worktree's tests alongside the real
    // ones — making results depend on which deliveries happen to be running.
    // HEL-880: this MUST be anchored to `<rootDir>` (mirroring
    // `modulePathIgnorePatterns` below), not a bare substring. Jest matches
    // `testPathIgnorePatterns` unanchored against each test's absolute path,
    // and a delivery worktree's own rootDir is itself nested under
    // `.claude/worktrees/<name>/...` — a bare "/.claude/worktrees/" pattern
    // matches every path when run from INSIDE a worktree, silently
    // discarding all of that worktree's own tests (0 collected, exits green
    // with `--passWithNoTests`). Anchoring to `<rootDir>` makes the pattern
    // only ever match a worktrees directory nested below wherever jest was
    // actually invoked from, so it excludes worktrees from the main
    // checkout's run without excluding a worktree's own tests from its own
    // run. The same holds for the folders at the repo root above: a branch
    // name can put `/frontend/` or `/e2e/` in a worktree's own path.
    "<rootDir>/.claude/worktrees/",
    // `.concertino/runs/*/evidence/` (gitignored) keeps the probe and mutant
    // specs that evaluators and skeptics leave behind. They import from
    // worktrees that cleanup has since deleted, so collecting them fails the
    // main checkout's pre-commit hook with "Cannot find module".
    "<rootDir>/.concertino/",
  ],
  // `testPathIgnorePatterns` stops those tests executing, but jest-haste-map
  // still crawls the worktrees and reports naming collisions on the duplicate
  // `helio` / `helio-mcp` / `helio-frontend` package.json names. Only
  // `modulePathIgnorePatterns` keeps them out of the module map entirely.
  modulePathIgnorePatterns: ["<rootDir>/.claude/worktrees/", "<rootDir>/.concertino/"],
  // HEL-1561: every collected test is a helio-mcp test; none may reach the production API host.
  setupFiles: ["<rootDir>/helio-mcp/src/testing/blockProdFetch.ts"],
  moduleFileExtensions: ["ts", "tsx", "js", "jsx", "json"],
  moduleNameMapper: { "^(\\.{1,2}/.*)\\.js$": "$1" },
  // HEL-2302: Jest doesn't check types; `check:helio-mcp-types` does (with the package's own options), and
  // `check:e2e-types` covers `scripts/` and `e2e/support`. `isolatedModules` turns the check off. CommonJS
  // because a NodeNext module would follow helio-mcp's `"type": "module"` here and emit ES modules.
  transform: {
    "^.+\\.tsx?$": [
      "ts-jest",
      { tsconfig: { module: "CommonJS", esModuleInterop: true, isolatedModules: true } },
    ],
  },
  // HEL-1442: local-only worker/memory/cache caps (empty under CI).
  ...localJestCaps(__dirname),
  // HEL-1601: opt-in per-test timing capture (only when HELIO_JEST_TIMING_DIR is set; `{}` otherwise).
  ...timingReporters("root", __dirname),
};
