// HEL-2298 cases of scripts/check-precommit-ci-parity.selftest.mjs: the shape of the hook. A line may skip a check in
// many ways, so the guard allows a few line shapes and fails on every other one; these are ways round it that it must
// refuse, plus the one allowed report-only block.

const ALWAYS = `npm run check:repo-integrity
npm run check:test-rules
npm run check:spec-structure
npm run check:openspec
npm run check:no-credential-leak
`;
const SKIP = `if [ "$(node scripts/precommit-scope.mjs)" = "reports-only" ]; then
  echo "code checks skipped"
  exit 0
fi
`;
const REST = "npm run lint\nnpm run check:schemas\nnpm test\n";
const SCRIPTS = [
  "lint",
  "check:repo-integrity",
  "check:test-rules",
  "check:spec-structure",
  "check:openspec",
  "check:no-credential-leak",
  "check:schemas",
];

const SHAPE = /may hold only/;
const SET_E = /`set -e` must stand before the first check/;

export function runHookShapeCases({ ciYaml, packageJsonScripts, expectPass, expectFailure }) {
  const args = (body, head = "set -e\n") => ({
    hookText: `#!/usr/bin/env sh\n${head}${body}`,
    ciYamlText: ciYaml({
      frontendRun: [...SCRIPTS.map((n) => `npm run ${n}`), "npm test"]
        .map((run) => `      - run: ${run}\n`)
        .join(""),
    }),
    packageJsonScripts,
  });

  expectPass(
    "(o) the report-only exit after the five always-run checks passes",
    args(`${ALWAYS}${SKIP}${REST}`),
  );
  expectFailure(
    "(p) an always-run check standing after the exit fails, naming it",
    args(
      `${ALWAYS.replace("npm run check:no-credential-leak\n", "")}${SKIP}npm run check:no-credential-leak\n`,
    ),
    /check:no-credential-leak` must always run and must stand before the report-only exit/,
  );

  // HEL-2305: check:test-rules reads removed-tests.json under openspec/changes/, so a report-only commit runs it too.
  expectFailure(
    "(p) check:test-rules standing after the exit fails, naming it",
    args(`${ALWAYS.replace("npm run check:test-rules\n", "")}${SKIP}npm run check:test-rules\n`),
    /check:test-rules` must always run and must stand before the report-only exit/,
  );

  const bodies = {
    "a second exit": `${ALWAYS}${SKIP}exit 0\n${REST}`,
    "an inline exit": `${ALWAYS}[ -n "$FAST" ] && exit 0\n${REST}`,
    "another condition": `${ALWAYS}${SKIP.replace('= "reports-only"', '!= "full"')}`,
    "a condition widened": `${ALWAYS}${SKIP.replace("]; then", '] || [ -n "$FAST" ]; then')}`,
    "a command in the block": `${ALWAYS}${SKIP.replace("  exit 0", "  npm run lint\n  exit 0")}`,
    "the block twice": `${ALWAYS}${SKIP}${SKIP}`,
    "the code checks wrapped in a condition": `${ALWAYS}${SKIP}if [ -z "$FAST" ]; then\n${REST}fi\n`,
    "jest behind ||": `${ALWAYS}${SKIP}npm run lint\n[ -n "$FAST" ] || npm test\n`,
    "jest behind a second staged-files test": `${ALWAYS}${SKIP}if git diff --cached --name-only | grep -q frontend; then\nnpm test\nfi\n`,
    "an always-run check wrapped in a condition": `${ALWAYS.replace(
      "npm run check:no-credential-leak\n",
      'if [ -n "$X" ]; then\nnpm run check:no-credential-leak\nfi\n',
    )}${SKIP}${REST}`,
    "a check made non-fatal with || true": `${ALWAYS}${SKIP}npm run lint || true\nnpm test\n`,
    "set +e later in the hook": `${ALWAYS}${SKIP}set +e\n${REST}`,
  };
  for (const [label, body] of Object.entries(bodies)) {
    expectFailure(`(q) ${label} fails`, args(body), SHAPE);
  }

  expectFailure("(r) a hook without `set -e` fails", args(`${ALWAYS}${SKIP}${REST}`, ""), SET_E);
  expectFailure(
    "(r) `set -e` after the first check fails",
    args(`${ALWAYS}set -e\n${SKIP}${REST}`, ""),
    SET_E,
  );
}
