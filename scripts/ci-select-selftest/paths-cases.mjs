// D3: which suites a changed path adds. An empty answer means documentation.
import assert from "node:assert/strict";
import { suitesFor } from "../ci-select/paths.mjs";
import { test } from "../ci-main-reuse-selftest/harness.mjs";

const BOTH = ["backend", "frontend"];
const F = ["frontend"];
const B = ["backend"];

const PATHS = [
  ["docs/user-reference-inventory.md", B],
  ["docs/helio-mcp-npm.md", F],
  ["docs/ci-suites.md", []],
  ["docs/releases/v0.11.0.md", []],
  // The type-check coverage jest test lists every tracked .ts file.
  ["docs/example.ts", BOTH],
  ["backend/scripts/example.tsx", BOTH],
  ["openspec/changes/x/probe.ts", []],
  ["CONTRIBUTING.md", []],
  ["CLAUDE.md", []],
  ["README.md", []],
  ["openspec/changes/x/design.md", []],
  ["openspec/changes/x/evidence/run.txt", []],
  ["backend/src/main/scala/com/helio/domain/panels/FormPanel.scala", BOTH],
  ["backend/src/main/scala/com/helio/domain/steps/CastStep.scala", BOTH],
  ["backend/src/main/scala/com/helio/domain/steps/ANewStep.scala", BOTH],
  ["backend/src/main/scala/com/helio/app/Main.scala", B],
  ["backend/build.sbt", B],
  ["backend/README.md", B],
  ["Dockerfile", B],
  [".dockerignore", B],
  ["frontend/src/app/App.tsx", F],
  ["frontend/src/README.md", F],
  ["e2e/hel503-palette-global-resource-search.spec.ts", F],
  ["playwright.config.ts", F],
  ["playwright.regression.config.ts", F],
  ["helio-mcp/src/server.ts", BOTH],
  ["helio-mcp/package.json", F],
  ["helio-mcp/README.md", F],
  [".github/workflows/ci.yml", BOTH],
  ["scripts/e2e-shard.mjs", BOTH],
  ["schemas/panels/panel.schema.json", BOTH],
  ["shared-test-fixtures/layout-validity.json", BOTH],
  ["infra/deploy-backend.sh", BOTH],
  [".claude/skills/helio-env-vars/SKILL.md", BOTH],
  [".claude/commands/release.md", BOTH],
  [".husky/pre-commit", BOTH],
  ["package.json", BOTH],
  ["tsconfig.json", BOTH],
  ["test-rules.json", BOTH],
  ["something-new/file.txt", BOTH],
  ["new-root-file", BOTH],
];

export function pathTests() {
  for (const [path, suites] of PATHS) {
    test(`paths: ${path} -> ${suites.join("+") || "documentation"}`, () =>
      assert.deepEqual([...suitesFor(path)].sort(), suites));
  }
}
