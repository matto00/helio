#!/usr/bin/env node
// Self-test for scripts/check-dependabot-groups.mjs: in-memory configs and
// manifests, no disk, git or subprocess. Every negative case asserts the REASON
// text, because a crash also "fails".
//
// A standalone script, not a jest test: the jest gate is vacuous inside a
// worktree (HEL-880), which is where these gates are verified.

import {
  FAMILIES,
  FORTAWESOME_GROUP,
  GOOD,
  MANIFEST,
  REACT_GROUP,
  args,
  bundle,
  config,
  expectFailure,
  expectPass,
  file,
  manifests,
  npmBlock,
  otherBlock,
  results,
} from "./check-dependabot-groups/selftest-fixtures.mjs";

const DEV_CATCH_ALL = `      dev-dependencies:
        dependency-type: "development"
`;
const withDeps = (deps) => ({ ...MANIFEST, dependencies: { ...MANIFEST.dependencies, ...deps } });
const without = (name) => FAMILIES.filter((f) => f.name !== name);

function familyCases() {
  expectFailure(
    "(a) ungrouped family",
    args(config(REACT_GROUP + bundle())),
    /family "fortawesome" is split\/ungrouped/,
  );
  const split = `      fortawesome-core:
        patterns:
          - "@fortawesome/fontawesome-svg-core"
      fortawesome-icons:
        patterns:
          - "@fortawesome/free-solid-svg-icons"
`;
  expectFailure(
    "(b) family split across two groups",
    args(config(split + REACT_GROUP + bundle())),
    /family "fortawesome" is split across 2 groups \(fortawesome-core, fortawesome-icons\)/,
  );
  expectFailure(
    "(c) a catch-all also matches a family member",
    args(config(DEV_CATCH_ALL + FORTAWESOME_GROUP + REACT_GROUP)),
    /family "react" is split across 2 groups .*@types\/react -> dev-dependencies/,
  );
  const ghost = {
    name: "ghost",
    ecosystem: "npm",
    directory: "/frontend",
    members: ["@fortawesome/fontawesome-svg-core", "package-that-was-removed"],
  };
  expectFailure(
    "(d) declared member absent from the manifest",
    args(config(GOOD), { families: [...FAMILIES, ghost] }),
    /declared member "package-that-was-removed" is not in \/frontend\/package\.json — stale declaration/,
  );
  expectFailure(
    "(e) production package on neither the family table nor the independent list",
    args(config(GOOD), { manifests: manifests(withDeps({ "react-grid-layout": "^2.2.2" })) }),
    /unaccounted production dependency "react-grid-layout"/,
  );
  expectPass("(f) families apart, one bundle, all covered", args(config(GOOD)));
  expectFailure(
    "(g) a mega-group holds every family",
    args(config(`      all:\n        patterns: ["*"]\n`)),
    /group "all" of family "react" also matches "axios"/,
  );
  expectFailure(
    "(h) a family group limited by level",
    args(
      config(
        FORTAWESOME_GROUP + REACT_GROUP + `        update-types: ["minor", "patch"]\n` + bundle(),
      ),
    ),
    /family "react": its group "react" sets update-types/,
  );
}

function levelAndOverlapCases() {
  const families = FORTAWESOME_GROUP + REACT_GROUP;
  expectFailure(
    "(i) a bundle without update-types",
    args(config(families + bundle({ types: null }))),
    /group "npm-minor-patch" sets no update-types/,
  );
  expectFailure(
    "(j) a bundle that lists major",
    args(config(families + bundle({ types: '["minor", "patch", "major"]' }))),
    /group "npm-minor-patch" lists update type "major"/,
  );
  expectFailure(
    "(k) a misspelled update type",
    args(config(families + bundle({ types: '["version-update:semver-minor"]' }))),
    /group "npm-minor-patch" lists update type "version-update:semver-minor"/,
  );
  expectFailure(
    "(l) a major group beside the bundle",
    args(config(GOOD + bundle({ name: "npm-major", types: '["major"]' }))),
    /"axios" matches 2 groups \(npm-minor-patch, npm-major\)/,
  );
  expectFailure(
    "(m) a family member the bundle does not exclude",
    args(config(families + bundle({ exclude: ["@fortawesome/*"] }))),
    /"react" matches 2 groups \(react, npm-minor-patch\)/,
  );
  expectFailure(
    "(n) a package no bundle takes",
    args(config(families + bundle({ types: '["patch"]' }))),
    /"axios" in \/frontend matches no minor and patch group/,
  );
  expectFailure(
    "(o) a security group",
    args(config(GOOD + `      sec:\n        applies-to: security-updates\n`)),
    /group "sec" sets applies-to: security-updates/,
  );
}

function shapeCases() {
  expectFailure(
    "(p) an unknown key in a group",
    args(config(GOOD.replace("exclude-patterns", "exclude-pattern"))),
    /unknown key "exclude-pattern" in group "npm-minor-patch"/,
  );
  expectFailure(
    "(q) an unknown key in a block",
    args(file(npmBlock(GOOD, 'directory: "/frontend"', "    open-pull-request-limit: 3\n"))),
    /unknown key "open-pull-request-limit" in the npm block/,
  );
  expectFailure(
    "(r) a listed npm directory without a package.json",
    args(file(npmBlock(GOOD, 'directories: ["/frontend", "/gone"]'))),
    /no package\.json for npm directory "\/gone"/,
  );
}

function directoryCases() {
  const markdown = `      markdown:
        patterns:
          - "react-markdown"
`;
  const block = npmBlock(
    FORTAWESOME_GROUP + REACT_GROUP + markdown + bundle({ exclude: excludeWithMarkdown() }),
    'directories: ["/", "/frontend"]',
  );
  const both = {
    "npm:/": { dependencies: { "react-markdown": "^10.0.0" } },
    "npm:/frontend": withDeps({ "react-markdown": "^10.0.0" }),
  };
  const family = (directory) => ({
    name: "markdown",
    ecosystem: "npm",
    directory,
    members: ["react-markdown"],
  });
  expectPass(
    "(s) one block, two directories, the family declared in both",
    args(file(block), {
      manifests: both,
      families: [...FAMILIES, family("/"), family("/frontend")],
    }),
  );
  expectFailure(
    "(t) a family name in a directory where the family is not declared",
    args(file(block), { manifests: both, families: [...FAMILIES, family("/frontend")] }),
    /"react-markdown" in \/ is not a declared member of family "markdown"/,
  );
}

function excludeWithMarkdown() {
  return ["@fortawesome/*", "react", "react-dom", "@types/react*", "react-markdown"];
}

function otherEcosystemCases() {
  const none = { families: without("fortawesome").filter((f) => f.name !== "react") };
  const run = (block) => args(file(block), { ...none, manifests: {} });
  const tool = `      tool:\n        patterns: ["a:tool"]\n        update-types: ["minor", "patch"]\n`;
  const sbt = (groups) => run(otherBlock("sbt", groups));
  expectPass(
    "(u) sbt: one bundle, the other group excluded from it",
    sbt(bundle({ name: "all", exclude: ["a:tool"] }) + tool),
  );
  expectFailure(
    "(v) sbt: a major group beside the bundle",
    sbt(
      bundle({ name: "all", exclude: [] }) +
        bundle({ name: "big", exclude: [], types: '["major"]' }),
    ),
    /2 groups match every sbt dependency \(all, big\)/,
  );
  expectFailure(
    "(w) sbt: a named group the bundle does not exclude",
    sbt(bundle({ name: "all", exclude: [] }) + tool),
    /pattern "a:tool" of group "tool" is not excluded from "all"/,
  );
  expectFailure(
    "(x) github-actions without a bundle for everything",
    run(otherBlock("github-actions", tool)),
    /github-actions has no minor and patch group with patterns \["\*"\]/,
  );
}

function ignoreCases() {
  const block = (rules, where = 'directory: "/frontend"') =>
    args(file(npmBlock(GOOD, where, `    ignore:\n${rules}`)));
  const major = 'update-types: ["version-update:semver-major"]';
  expectFailure(
    "(y) an unknown key in an ignore rule",
    block(`      - dependency-name: "axios"\n        update-type: ["x"]\n`),
    /unknown key "update-type" in ignore rule "axios" of the npm block/,
  );
  expectFailure(
    "(z) an ignore rule without dependency-name",
    block(`      - dependency: "axios"\n        ${major}\n`),
    /an ignore rule of the npm block has no dependency-name/,
  );
  expectFailure(
    "(aa) an ignore rule with a wrong update type",
    block(`      - dependency-name: "axios"\n        update-types: ["semver-major"]\n`),
    /ignore rule "axios" of the npm block lists update type "semver-major"/,
  );
  expectFailure(
    "(bb) an ignore rule that hides every update",
    block(`      - dependency-name: "axios"\n`),
    /ignore rule "axios" of the npm block has no update-types/,
  );
  expectFailure(
    "(cc) a new ignore rule with versions",
    block(`      - dependency-name: "axios"\n        versions: [">=2"]\n`),
    /ignore rule "axios" of the npm block uses versions/,
  );
  expectPass("(dd) a level rule", block(`      - dependency-name: "axios"\n        ${major}\n`));
  expectFailure(
    "(nn) a typescript rule with versions",
    block(`      - dependency-name: "typescript"\n        versions: [">=7"]\n`),
    /ignore rule "typescript" of the npm block uses versions/,
  );
  expectFailure(
    "(oo) versions beside update-types",
    block(`      - dependency-name: "eslint"\n        versions: [">=10"]\n        ${major}\n`),
    /ignore rule "eslint" of the npm block uses versions/,
  );
  expectFailure(
    "(pp) an allow list",
    args(
      file(
        npmBlock(GOOD, 'directory: "/frontend"', `    allow:\n      - dependency-name: "axios"\n`),
      ),
    ),
    /the npm block sets allow/,
  );
}

function fileCases() {
  const rule = `    ignore:\n      - dependency-name: "axios"\n        update-types: ["version-update:semver-major"]\n`;
  expectFailure(
    "(ee) a second ignore key in one block",
    args(file(npmBlock(GOOD, 'directory: "/frontend"', rule + rule))),
    /duplicate key "ignore"/,
  );
  expectFailure(
    "(ff) a line at an indentation that belongs nowhere",
    args(file(npmBlock(GOOD, 'directory: "/frontend"', `   labels: ["x"]\n`))),
    /unparsable line/,
  );
  const sbt = (name, pattern) =>
    `      ${name}:\n        patterns: ["${pattern}"]\n        update-types: ["minor", "patch"]\n`;
  expectFailure(
    "(gg) sbt: two named groups that overlap",
    args(
      file(
        otherBlock(
          "sbt",
          sbt("apache", "org.apache.*") +
            sbt("parquet", "org.apache.parquet:*") +
            bundle({ name: "all", exclude: ["org.apache.*", "org.apache.parquet:*"] }),
        ),
      ),
      { families: [], manifests: {} },
    ),
    /pattern "org\.apache\.parquet:\*" of group "parquet" is not excluded from "apache"/,
  );
  expectFailure(
    "(hh) a required update block is missing",
    args(config(GOOD), { ecosystems: undefined }),
    /no update block for "sbt"/,
  );
  expectFailure(
    "(ii) a wrong applies-to value",
    args(config(GOOD + `      sec:\n        applies-to: security-update\n`)),
    /group "sec" sets applies-to "security-update"/,
  );
  expectFailure(
    "(jj) a wrong schedule interval",
    args(config(GOOD).replace('"weekly"', '"week"')),
    /the npm block sets schedule interval "week"/,
  );
}

/** A list too long for one line, as Prettier writes it. */
const wrapped = (items, pad) =>
  `${pad}[\n${items.map((i) => `${pad}  "${i}",\n`).join("")}${pad}]\n`;

function listCases() {
  const levels = ["patch", "minor", "major"].map((level) => `version-update:semver-${level}`);
  const rule = (list) =>
    `    ignore:\n      - dependency-name: "axios"\n        update-types:\n${list}`;
  const groups =
    FORTAWESOME_GROUP +
    REACT_GROUP +
    bundle({ types: null }) +
    `        update-types:\n${wrapped(["minor", "patch"], "          ")}`;
  const where = 'directory: "/frontend"';
  expectPass(
    "(kk) lists wrapped over several lines",
    args(file(npmBlock(groups, where, rule(wrapped(levels, "          "))))),
  );
  expectFailure(
    "(ll) a list that is never closed",
    args(file(npmBlock(GOOD, where, rule(`          [\n            "${levels[0]}",\n`)))),
    /unclosed "\[" on line \d+/,
  );
  expectFailure(
    "(mm) both directory and directories",
    args(file(npmBlock(GOOD, 'directory: "/frontend"\n    directories: ["/frontend"]'))),
    /the npm block sets both directory and directories/,
  );
}

console.log("check-dependabot-groups.selftest: running fixture cases\n");
listCases();
ignoreCases();
fileCases();
familyCases();
levelAndOverlapCases();
shapeCases();
directoryCases();
otherEcosystemCases();
const total = results.passed + results.failed;
console.log(`\n${results.passed} passed, ${results.failed} failed, ${total} total`);
if (total !== 42) {
  console.error(`check-dependabot-groups.selftest: expected 42 cases, ran ${total} — failing.`);
  process.exit(1);
}
if (results.failed > 0) process.exit(1);
