import { test } from "node:test";
import assert from "node:assert/strict";

import { assertFails, assertPasses, judge } from "./fixture.mjs";
import { entry, NOTE, scalaSpec } from "./sources.mjs";

const X = "backend/src/test/scala/com/x/XSpec.scala";
const Y = "backend/src/test/scala/com/x/y/XSpec.scala";

const FORMS = scalaSpec(`
  "a thing" should {
    "plain" in { a shouldBe "}" }
    s"interpolated $x \${y("{")}" in { succeed }
    """triple "quoted" one""" in { succeed; succeed }
    "tagged" taggedAs Slow in { b shouldBe '"' }
    "skipped" ignore { c }
    "joined over " +
      "two " + name +
      " lines" in { d }
    test("funsuite style") { e }
    // "commented" in { no }
    /* "also commented" in { no } */
  }
  private def check(name: String) =
    name in { f }`);

test("scala: every title form is read, comments are not", () => {
  const result = judge({ [X]: FORMS }, { [X]: scalaSpec("") });
  const titles = result.failures.map((f) => f.title).sort();
  assert.deepEqual(
    titles,
    [
      'interpolated $x ${y("{")}',
      '"joined over two " + name + " lines"',
      "name",
      "plain",
      "skipped",
      "tagged",
      'triple "quoted" one',
      "funsuite style",
    ].sort(),
  );
});

test("scala: a removed test fails, a moved spec does not", () => {
  const old = scalaSpec(`"one" in { a }\n"two" in { b }`);
  assertFails(judge({ [X]: old }, { [X]: scalaSpec(`"one" in { a }`) }), "removal", /two/);
  assertPasses(judge({ [X]: old }, { [X]: null, [Y]: `// moved\n${old}` }));
});

const HELPERS = scalaSpec(
  `  family("GET /a") { get("/a") }\n  family("GET /b") { get("/b") }\n  behave like refused("c")`,
);

test("scala: a deleted file with no recognised test counts as one removed test", () => {
  assertFails(judge({ [X]: HELPERS }, { [X]: null }), "removal", /\(whole file\)/);
  const survivor = "backend/src/test/scala/com/x/OtherSpec.scala";
  const changes = {
    [X]: null,
    [survivor]: scalaSpec(`"kept" in { k }`),
    [NOTE]: entry([{ file: X, title: "(whole file)" }], { file: survivor, title: "kept" }),
  };
  assertPasses(judge({ [X]: HELPERS }, changes));
});

test("scala: a moved file with no recognised test is paired, not reported as deleted", () => {
  assertPasses(
    judge({ [X]: HELPERS }, { [X]: null, [Y]: HELPERS.replace("package p", "package p.y") }),
  );
});

test("scala: a source that can't be read fails and is named", () => {
  assertFails(judge({}, { [X]: `class A { "x in { }\n` }), "parse", /XSpec/);
});

test('scala: a test turned into `"title".startedWith(group)` is still the same test', () => {
  const old = scalaSpec(`"ends at the deadline" in { a }`);
  const together = scalaSpec(
    `"ends at the deadline".startedWith(cases)(serving(silent) { s => a })`,
  );
  assertPasses(judge({ [X]: old }, { [X]: together }));
  assertFails(judge({ [X]: together }, { [X]: scalaSpec("") }), "removal", /ends at the deadline/);
});
