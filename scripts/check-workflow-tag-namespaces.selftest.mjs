#!/usr/bin/env node
// HEL-1561: selftest for check-workflow-tag-namespaces.mjs. The good set must pass; every mutation must fail.

import assert from "node:assert/strict";
import {
  PUBLISH_WORKFLOW,
  checkNamespaces,
  globToRegExp,
  pushMatchesTag,
  tagFilterMatches,
} from "./check-workflow-tag-namespaces.mjs";

// glob semantics
assert.equal(tagFilterMatches(["v*"], "v0.10.0"), true);
assert.equal(tagFilterMatches(["v*"], "helio-mcp-v0.1.0"), false);
assert.equal(tagFilterMatches(["helio-mcp-v*"], "helio-mcp-v0.1.0"), true);
assert.equal(tagFilterMatches(["helio-mcp-v*"], "v0.10.0"), false);
assert.equal(tagFilterMatches(["*"], "helio-mcp-v0.1.0"), true);
assert.equal(tagFilterMatches(["*"], "a/b"), false, "* does not cross /");
assert.equal(tagFilterMatches(["**"], "a/b"), true);
assert.equal(tagFilterMatches(["v*", "!v0.9*"], "v0.9.1"), false);
assert.equal(tagFilterMatches(["v[0-9]*"], "v1"), true);
assert.equal(tagFilterMatches(["v1?"], "v"), true, "? is zero or one of the preceding character");
assert.equal(tagFilterMatches(["v1?"], "v11"), false);
assert.equal(tagFilterMatches(["v1?"], "v1"), true);
assert.equal(tagFilterMatches(["v1+"], "v111"), true);
assert.throws(() => globToRegExp("[abc"));

// HEL-1960: bracket negation is not GitHub filter syntax; reject it rather than guess its meaning
assert.throws(() => globToRegExp("v[^0]*"), /bracket negation/);
assert.throws(() => globToRegExp("v[!0]*"), /bracket negation/);
assert.throws(() => tagFilterMatches(["!v[^0]*"], "v1"), /bracket negation/);
assert.equal(tagFilterMatches(["v[0-9]*"], "v1"), true, "a plain class still works");
assert.equal(tagFilterMatches(["v[a^]"], "v^"), true, "^ not first in a class is a member");

// a metacharacter in a pattern matches only literally (CodeQL js/incomplete-sanitization)
assert.equal(
  tagFilterMatches(["a\\d"], "a5"),
  false,
  "backslash-d is a literal d, not a digit class",
);
assert.equal(tagFilterMatches(["a\\d"], "ad"), true);
assert.equal(
  tagFilterMatches(["a\\\\b"], "a\\b"),
  true,
  "escaped backslash is one literal backslash",
);
assert.equal(tagFilterMatches(["v1.0"], "v1x0"), false, ". is literal");
assert.equal(tagFilterMatches(["v{2}"], "vv"), false, "{2} is literal");
assert.equal(tagFilterMatches(["v{2}"], "v{2}"), true);
assert.equal(tagFilterMatches(["a|b"], "a"), false, "| is literal");
assert.equal(tagFilterMatches(["(a)"], "a"), false, "() are literal");
assert.equal(tagFilterMatches(["a^b$"], "a^b$"), true, "^ and $ are literal");
assert.equal(tagFilterMatches(["a]"], "a]"), true, "] is literal");
assert.equal(tagFilterMatches(["a\\*"], "a*"), true, "escaped * is a literal star");
assert.equal(tagFilterMatches(["a\\*"], "azz"), false);

const publish = { on: { push: { tags: ["helio-mcp-v*"] } } };
const cd = { on: { push: { tags: ["v*"] } } };
const ci = { on: { push: { branches: ["main"] }, pull_request: { branches: ["main"] } } };
const good = () => ({
  [PUBLISH_WORKFLOW]: structuredClone(publish),
  "cd.yml": structuredClone(cd),
  "ci.yml": structuredClone(ci),
});

assert.deepEqual(checkNamespaces(good()), [], "the good set passes");

function mutant(name, mutate) {
  const w = good();
  mutate(w);
  const errors = checkNamespaces(w);
  assert.ok(errors.length > 0, `mutation "${name}" must be reported`);
}

mutant("publish filter *", (w) => (w[PUBLISH_WORKFLOW].on.push.tags = ["*"]));
mutant("publish filter v*", (w) => (w[PUBLISH_WORKFLOW].on.push.tags = ["v*"]));
mutant("CD filter *", (w) => (w["cd.yml"].on.push.tags = ["*"]));
mutant("CD filter helio-mcp-v*", (w) => (w["cd.yml"].on.push.tags = ["helio-mcp-v*"]));
mutant("ci.yml bare `on: push`", (w) => (w["ci.yml"].on = "push"));
mutant("ci.yml `on: [push]`", (w) => (w["ci.yml"].on = ["push", "pull_request"]));
mutant("ci.yml push with no filters", (w) => (w["ci.yml"].on = { push: null }));
mutant(
  "a workflow with tags-ignore: [v*] only",
  (w) => (w["ci.yml"].on = { push: { "tags-ignore": ["v*"] } }),
);
mutant("publish also on workflow_dispatch", (w) => (w[PUBLISH_WORKFLOW].on.workflow_dispatch = {}));
mutant("publish also on pull_request", (w) => (w[PUBLISH_WORKFLOW].on.pull_request = {}));
mutant("publish with a branches filter", (w) => (w[PUBLISH_WORKFLOW].on.push.branches = ["main"]));
mutant("publish workflow missing", (w) => delete w[PUBLISH_WORKFLOW]);

// non-mutants that must stay clean
assert.equal(
  pushMatchesTag({ push: { branches: ["main"] } }, "helio-mcp-v0.1.0"),
  false,
  "branches-only matches no tag",
);
assert.equal(
  pushMatchesTag({ push: { "tags-ignore": ["helio-mcp-v*"] } }, "helio-mcp-v0.1.0"),
  false,
);
assert.equal(pushMatchesTag({ schedule: [{ cron: "* * * * *" }] }, "helio-mcp-v0.1.0"), false);

console.log("check-workflow-tag-namespaces selftest: OK");
