// Which suites a changed path adds (D3). Both suites is the answer for anything not known here. Documentation adds
// none. scripts/ci-select-selftest/drift.mjs keeps the map true against what the tests really read. Node built-ins only.

const BOTH = ["frontend", "backend"];
const FRONTEND = ["frontend"];
const BACKEND = ["backend"];

/** Every tracked top-level entry; a new one must be added here (selftest) with a rule below, or it counts as both. */
export const TOP_LEVEL = [
  ".audit-ci.jsonc",
  ".claude",
  ".dockerignore",
  ".env.example",
  ".github",
  ".gitignore",
  ".husky",
  ".prettierignore",
  "CLAUDE.md",
  "CODE_OF_CONDUCT.md",
  "CONTRIBUTING.md",
  "DESIGN.md",
  "Dockerfile",
  "LICENSE",
  "MISTAKES.md",
  "README.md",
  "SECURITY.md",
  "backend",
  "concertino.config.json",
  "docs",
  "e2e",
  "eslint.config.cjs",
  "frontend",
  "helio-mcp",
  "infra",
  "jest.config.cjs",
  "openspec",
  "package-lock.json",
  "package.json",
  "playwright.config.ts",
  "playwright.devplan.config.ts",
  "playwright.regression.config.ts",
  "prettier.config.cjs",
  "schemas",
  "scripts",
  "shared-test-fixtures",
  "test-rules.json",
  "tsconfig.json",
];

const JAVA = "backend/src/main/scala/com/helio";
const RESOURCES = "backend/src/test/resources";
// Backend files a jest test reads; a trailing `/` covers everything below.
const READ_BY_JEST = [
  `${JAVA}/api/protocols/pipelines/PipelineScheduleProtocol.scala`,
  `${JAVA}/domain/model/PipelineStep.scala`,
  `${JAVA}/domain/model/model.scala`,
  `${JAVA}/domain/panels/FormPanel.scala`,
  `${JAVA}/domain/steps/`,
  `${JAVA}/services/auth/UserTierConfig.scala`,
  `${JAVA}/services/pipelines/OutputControlEligibility.scala`,
  "backend/src/main/resources/db/migration/V156__soften_dashboard_appearance_presets.sql",
  `${RESOURCES}/analyze/step-config-invalid-cost-verdict.json`,
  `${RESOURCES}/db/fixtures/hel1410-v118-expected-configs.json`,
  `${RESOURCES}/telemetry/client-wire-batch.json`,
  `${RESOURCES}/validate-expression/type-error-response.json`,
];
// Frontend files a Scala test reads.
const READ_BY_SCALA = [
  "frontend/src/features/pipelines/state/__fixtures__/nodeCapabilitiesParity.json",
  "frontend/src/features/pipelines/ui/outputEditor/outputKinds.ts",
];

const under = (path, entry) => (entry.endsWith("/") ? path.startsWith(entry) : path === entry);

// First match wins.
const RULES = [
  [(p) => p === "docs/user-reference-inventory.md", BACKEND],
  [(p) => p === "docs/helio-mcp-npm.md", FRONTEND],
  // scripts/type-check-coverage.test.js (jest) judges every tracked TypeScript file outside openspec/.
  [(p) => /^(docs|backend)\/.*\.tsx?$/.test(p), BOTH],
  [(p) => /^(docs|openspec)\//.test(p) || /^[^/]+\.md$/.test(p), []],
  [(p) => [...READ_BY_JEST, ...READ_BY_SCALA].some((entry) => under(p, entry)), BOTH],
  [(p) => p.startsWith("backend/") || p === "Dockerfile" || p === ".dockerignore", BACKEND],
  [(p) => /^(frontend|e2e)\//.test(p) || /^playwright[^/]*\.config\.ts$/.test(p), FRONTEND],
  [(p) => p.startsWith("helio-mcp/src/"), BOTH],
  [(p) => p.startsWith("helio-mcp/"), FRONTEND],
];

export const suitesFor = (path) => (RULES.find(([matches]) => matches(path))?.[1] ?? BOTH).slice();

export const isDocumentation = (path) => suitesFor(path).length === 0;
