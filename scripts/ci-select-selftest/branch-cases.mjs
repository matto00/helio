// D2 (branch names) and D13 (the full-test reason).
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { classifyBranch, fullTestReason } from "../ci-select/branch.mjs";
import { test } from "../ci-main-reuse-selftest/harness.mjs";

const KINDS = [
  ["feature/frontend/some-description/HEL-123", "frontend"],
  ["task/frontend/some-description/HEL-123", "frontend"],
  ["bug/backend/some-description/HEL-1", "backend"],
  ["task/full-test/branch-suite-selection/HEL-2334", "full-test"],
  ["task/frontend/some-description/hel-123", "frontend"],
  ["bug/some-description/HEL-1", "both"],
  ["feature/incremental-source-sync/HEL-606", "both"],
  ["docs/update-some-doc/HEL-123", "docs"],
  ["rc/0.11.0/HEL-2400", "rc"],
  ["dependabot/npm_and_yarn/x", "both"],
  ["dependabot/npm_and_yarn/frontend/react-19.2.0", "both"],
  ["stack/STACK-3/a1/HEL-1", "both"],
  ["revert-1622-task/x/HEL-1", "both"],
  ["task/x", "both"],
  ["main-fix", "both"],
];

const RED = [
  "task/frontned/some-description/HEL-1",
  "task/frontend/some-description/more/HEL-1",
  "bug/some/description/HEL-1",
  "task/frontend/HEL-1",
  "task/full-test/HEL-1",
  "task/frontend/some-description",
  "feature/backend/some-description/TICKET-1",
  "docs/HEL-1",
  "docs/frontend/some-description/HEL-1",
  "docs/some-description",
  "rc/0.11/HEL-1",
  "rc/v0.11.0/HEL-1",
  "rc/0.11.0",
  "rc/0.11.0/notes/HEL-1",
];

const REASON = [
  ["Full-test reason: it replaces the sign-in library", "it replaces the sign-in library"],
  ["## Notes\r\nFull-test reason: routing changes\r\nmore", "routing changes"],
  ["<!-- Full-test reason: x -->\nFull-test reason: new server jar", "new server jar"],
  ["full-test reason:  the CI setup changes ", "the CI setup changes"],
];

const NO_REASON = [
  "",
  null,
  "a body with no such line",
  "Full-test reason:",
  "Full-test reason:   ",
  "Full-test reason: <which fault only the browser tests can catch>",
  "Full-test reason: none",
  "Full-test reason: N/A",
  "Full-test reason: to be safe",
  "Full-test reason: To be safe.",
  "<!-- Full-test reason: the sign-in library -->",
  "<!--\nFull-test reason: the sign-in library\n-->",
  "<!-- unclosed\nFull-test reason: the sign-in library",
  "`Full-test reason: <text>`",
];

export function branchTests() {
  test("reason: the untouched pull request template gives none", () => {
    const template = new URL("../../.github/PULL_REQUEST_TEMPLATE.md", import.meta.url);
    const text = readFileSync(template, "utf8");
    assert.match(text, /Full-test reason:/);
    assert.equal(fullTestReason(text), null);
    const filled = `${text}\nFull-test reason: the sign-in library changed\n`;
    assert.equal(fullTestReason(filled), "the sign-in library changed");
  });

  for (const [name, kind] of KINDS) {
    test(`branch: ${name} is ${kind}`, () => assert.equal(classifyBranch(name).kind, kind));
  }
  test("branch: an rc name carries its version", () =>
    assert.equal(classifyBranch("rc/1.2.30/HEL-4").version, "1.2.30"));
  for (const name of RED) {
    test(`branch: ${name} is red and lists the valid forms`, () => {
      assert.throws(
        () => classifyBranch(name),
        (e) =>
          [/frontend/, /backend/, /full-test/, /docs\//, /rc\//].every((re) => re.test(e.message)),
      );
    });
  }
  for (const [body, reason] of REASON) {
    test(`reason: found in ${JSON.stringify(body)}`, () =>
      assert.equal(fullTestReason(body), reason));
  }
  for (const body of NO_REASON) {
    test(`reason: none in ${JSON.stringify(body)}`, () => assert.equal(fullTestReason(body), null));
  }
}
