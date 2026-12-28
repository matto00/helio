// Ways round the check that a review found (evaluation-1.md), and the guards that had no case.
import { test } from "node:test";
import assert from "node:assert/strict";
import { rmSync } from "node:fs";
import { join } from "node:path";

import { assertFails, assertPasses, commit, git, judge, repo, run, stage } from "./fixture.mjs";
import { browserTest, entry, jestFile, NOTE, scalaSpec, spec } from "./sources.mjs";

const X = "backend/src/test/scala/com/x/XSpec.scala";
const Y = "backend/src/test/scala/com/x/YSpec.scala";
const notes = (result) => result.notes.join("\n");

const WRAPPED = scalaSpec(`  "refuse with no StartupMessage" in withServer(plain) { fake =>
    fake.startups shouldBe empty
    refusal(fake) shouldBe a[SqlTlsRefusedException]
  }`);
const UNRELATED = scalaSpec(`  "draw a border" in withServer(plain) { _ =>
    1 shouldBe 1
  }`);

test("scala: the same wrapper in one file does not make two tests one", () => {
  assertFails(judge({ [X]: WRAPPED }, { [X]: UNRELATED }), "removal", /StartupMessage/);
});

test("scala: the same wrapper in another file does not make two tests one", () => {
  assertFails(judge({ [X]: WRAPPED }, { [X]: null, [Y]: UNRELATED }), "removal", /StartupMessage/);
});

test("scala: a body behind a qualified wrapper is read to its end", () => {
  const at = (title, word) =>
    scalaSpec(`  "${title}" in a.b.c.withServer[Int](plain)(implicitly) { _ => ${word} }`);
  assertFails(judge({ [X]: at("first", "one") }, { [X]: at("second", "two") }), "removal", /first/);
});

test("pairs that share neither file nor title are noted", () => {
  const moved = 'it("renamed", () => {\n  expect("one").toBeTruthy();\n});\n';
  const changes = { "src/a.test.ts": jestFile("stays"), "src/b.test.ts": moved };
  const result = judge({ "src/a.test.ts": jestFile("one", "stays") }, changes);
  assertPasses(result);
  assert.match(notes(result), /"one".*"renamed"/);
});

for (const ending of ["js", "jsx", "tsx", "mjs", "cjs", "mts", "cts"]) {
  test(`label: a new e2e spec ending in .${ending} is a browser test`, () => {
    assertFails(judge({}, { [`e2e/x.spec.${ending}`]: browserTest("fresh") }), "label", /fresh/);
  });
}

const SUITE = 'import { describeNav } from "./support/nav";\n';
const call = (theme) => `${SUITE}describeNav("${theme}");\n`;

test("suite: a new spec file in which no test is read fails as label", () => {
  const result = judge(
    { "e2e/nav-light.spec.ts": call("light") },
    { "e2e/nav-dark.spec.ts": call("dark") },
  );
  assertFails(result, "label", /nav-dark\.spec\.ts[\s\S]*test\.describe/);
});

test("suite: a labelled describe around the call passes, an unlisted tag does not", () => {
  const wrapped = (tag) =>
    `${SUITE}test.describe("nav", { tag: "${tag}" }, () => {\n  describeNav("dark");\n});\n`;
  assertPasses(judge({}, { "e2e/nav-dark.spec.ts": wrapped("@colour") }));
  assertFails(judge({}, { "e2e/nav-dark.spec.ts": wrapped("@other") }), "label");
});

test("suite: a moved file does not fail", () => {
  const base = { "e2e/nav-light.spec.ts": call("light") };
  assertPasses(judge(base, { "e2e/nav-light.spec.ts": null, "e2e/nav.spec.ts": call("light") }));
});

test("suite: a split file does not fail", () => {
  const two = `${SUITE}describeNav("light");\ndescribeNav("dark");\n`;
  const changes = { "e2e/nav.spec.ts": call("light"), "e2e/nav-dark.spec.ts": call("dark") };
  assertPasses(judge({ "e2e/nav.spec.ts": two }, changes));
});

test("suite: a copy beside an edited original still fails", () => {
  const changes = {
    "e2e/nav-light.spec.ts": `// edited\n${call("light")}`,
    "e2e/nav-again.spec.ts": call("light"),
  };
  assertFails(judge({ "e2e/nav-light.spec.ts": call("light") }, changes), "label");
});

test("suite: the note on a changed file says new tests are not seen either", () => {
  const result = judge({ "e2e/nav.spec.ts": call("light") }, { "e2e/nav.spec.ts": call("dark") });
  assert.match(notes(result), /neither a new nor a removed test/);
});

test("loop: the message's own placeholder is not a reason", () => {
  const block = `// sweep: <at least three words>\nfor (const theme of ["light", "dark"]) {\n${browserTest("t", "", "@layout")}\n}`;
  assertFails(judge({}, { "e2e/f.spec.ts": spec(block) }), "loop");
});

const A = "src/a.test.ts";
const two = [{ file: A, title: "two" }];

test("removal: a survivor in a file the change does not touch is found", () => {
  const base = { [A]: jestFile("two"), "src/kept.test.ts": jestFile("kept") };
  const changes = {
    [A]: "export {};\n",
    [NOTE]: entry(two, { file: "src/kept.test.ts", title: "kept" }),
  };
  assertPasses(judge(base, changes));
});

const skipped = [
  ["test.skip", 'it.skip("kept", () => {});\n'],
  ["test.fixme", 'test.fixme("kept", () => {});\n'],
  ["xit", 'xit("kept", () => {});\n'],
  ["describe.skip", `describe.skip("d", () => {\n${jestFile("kept")}});\n`],
];

for (const [name, source] of skipped) {
  test(`removal: a survivor that is skipped by ${name} is refused`, () => {
    const changes = { [A]: source, [NOTE]: entry(two, { file: A, title: "kept" }) };
    assertFails(judge({ [A]: jestFile("two") }, changes), "removal", /skipped/);
  });
}

test("removal: an ignored Scala survivor is refused", () => {
  const changes = {
    [X]: scalaSpec('  "kept" ignore { k }'),
    [NOTE]: entry([{ file: X, title: "two" }], { file: X, title: "kept" }),
  };
  assertFails(judge({ [X]: scalaSpec('  "two" in { t }') }, changes), "removal", /skipped/);
});

test("parse: an unreadable head file fails and says it is the head side", () => {
  assertFails(judge({}, { [A]: "it('x', () => {\n" }), "parse", /head[\s\S]*fix the file/);
});

test("parse: an unreadable base file is noted and does not lock the lane out", () => {
  const result = judge({ [A]: "it('x', () => {\n" }, { [A]: jestFile("x") });
  assertPasses(result);
  assert.match(notes(result), /can't parse.*base/i);
});

test("parse: deleting an unreadable base test file still asks for a survivor", () => {
  assertFails(judge({ [A]: "it('x', () => {\n" }, { [A]: null }), "removal", /\(whole file\)/);
});

test("tree: an index with unmerged files fails", () => {
  const dir = repo({ "a.txt": "base" });
  commit(dir, { "a.txt": "lane" });
  git(dir, ["checkout", "-q", "main"]);
  commit(dir, { "a.txt": "main" });
  git(dir, ["update-ref", "refs/remotes/origin/main", "HEAD"]);
  git(dir, ["checkout", "-q", "lane"]);
  assert.throws(() => git(dir, ["merge", "main"]));
  assertFails(run(dir), "tree", /unmerged/);
});

test("tree: a changed file whose content can't be read fails", () => {
  const dir = repo();
  stage(dir, { [A]: jestFile("lost") });
  const oid = git(dir, ["rev-parse", `:${A}`]);
  rmSync(join(dir, ".git", "objects", oid.slice(0, 2), oid.slice(2)));
  assertFails(run(dir), "tree", /can't read src\/a\.test\.ts/);
});

const group = (name, ids) =>
  `import { registerSuite } from "./support/suite";\nregisterSuite("${name}", [${ids.map((id) => `"${id}"`).join(", ")}]);\n`;

test("suite: list entries moved into a new file's call are a split", () => {
  const base = { "e2e/modal-shell.spec.ts": group("shell", ["palette", "launcher", "mfa"]) };
  const changes = {
    "e2e/modal-shell.spec.ts": group("shell", ["palette", "launcher"]),
    "e2e/modal-settings.spec.ts": group("settings", ["mfa"]),
  };
  assertPasses(judge(base, changes));
});

test("suite: a new list entry, or one that stayed behind, is new", () => {
  const base = { "e2e/modal-shell.spec.ts": group("shell", ["palette", "mfa"]) };
  const shell = group("shell", ["palette"]);
  for (const ids of [["mfa", "brand-new"], ["palette"], []]) {
    const changes = { "e2e/modal-shell.spec.ts": shell, "e2e/other.spec.ts": group("x", ids) };
    assertFails(judge(base, changes), "label", /other\.spec\.ts/);
  }
});

test("suite: an entry that left a file excuses one new entry only", () => {
  const base = { "e2e/modal-shell.spec.ts": group("shell", ["palette", "mfa"]) };
  const shell = { "e2e/modal-shell.spec.ts": group("shell", ["palette"]) };
  const twoFiles = {
    ...shell,
    "e2e/light.spec.ts": group("light", ["mfa"]),
    "e2e/dark.spec.ts": group("dark", ["mfa"]),
  };
  const dark = group("dark", ["mfa"]).split("\n")[1];
  const oneFile = { ...shell, "e2e/both.spec.ts": `${group("light", ["mfa"])}${dark}\n` };
  for (const changes of [twoFiles, oneFile]) assertFails(judge(base, changes), "label");
});

test("suite: an entry taken by an existing file excuses no new one", () => {
  const base = {
    "e2e/modal-shell.spec.ts": group("shell", ["palette", "mfa"]),
    "e2e/light.spec.ts": group("light", ["launcher"]),
  };
  const changes = {
    "e2e/modal-shell.spec.ts": group("shell", ["palette"]),
    "e2e/light.spec.ts": group("light", ["launcher", "mfa"]),
    "e2e/dark.spec.ts": group("dark", ["mfa"]),
  };
  assertFails(judge(base, changes), "label", /dark\.spec\.ts/);
});

const tall = (name, ids) =>
  `import { registerSuite } from "./support/suite";\nregisterSuite("${name}", [\n${ids.map((id) => `  "${id}",\n`).join("")}]);\n`;

test("suite: one entry excuses one new file when the lists span lines", () => {
  const base = {
    "e2e/modal-light.spec.ts": tall("light", ["palette", "mfa"]),
    "e2e/modal-dark.spec.ts": tall("dark", ["launcher"]),
  };
  const changes = {
    "e2e/modal-light.spec.ts": tall("light", ["palette"]),
    "e2e/modal-dark.spec.ts": `// edited\n${tall("dark", ["launcher"])}`,
    "e2e/settings-light.spec.ts": tall("light", ["mfa"]),
    "e2e/settings-dark.spec.ts": tall("dark", ["mfa"]),
  };
  assertFails(judge(base, changes), "label", /settings-(light|dark)\.spec\.ts/);
  delete changes["e2e/settings-dark.spec.ts"];
  assertPasses(judge(base, changes));
});

const LONGER_BODIES = [
  ["a mixed-in fixture", (word) => `new Fixture with Other { ${word} }`],
  ["a call on a wrapper's result", (word) => `withServer(plain).run { _ => ${word} }`],
  ["try and finally", (word) => `try { setUp() } finally { ${word} }`],
  ["finally on its own line", (word) => `try { setUp() }\n  finally { ${word} }`],
];

for (const [name, body] of LONGER_BODIES) {
  test(`scala: a body with ${name} is read to its end`, () => {
    const at = (title, word) => scalaSpec(`  "${title}" in ${body(word)}`);
    const changes = { [X]: at("second", "two") };
    assertFails(judge({ [X]: at("first", "one") }, changes), "removal", /first/);
  });
}

test("scala: two tests on one line stay two tests", () => {
  const base = scalaSpec('  "one" in { a }; "two" in { b }');
  assertFails(judge({ [X]: base }, { [X]: scalaSpec('  "one" in { a }') }), "removal", /two/);
});
