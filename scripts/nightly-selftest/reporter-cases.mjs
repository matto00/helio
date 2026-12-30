// The failed-test reporter, run by real Playwright on a planted failing spec, and its wiring.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { at, load, REPO_ROOT, resolvePackage } from "./subject.mjs";

function planted(mode, list = false) {
  const output = mkdtempSync(join(tmpdir(), "nightly-planted-"));
  const done = spawnSync(
    process.execPath,
    [
      resolvePackage("@playwright/test/cli"),
      "test",
      "-c",
      "scripts/nightly-selftest/reporter-fixture/playwright.config.mjs",
      ...(list ? ["--list"] : []),
    ],
    {
      cwd: REPO_ROOT,
      encoding: "utf8",
      env: {
        PATH: process.env.PATH,
        HOME: process.env.HOME,
        PLANTED_MODE: mode,
        PLANTED_OUTPUT: output,
        PLANTED_REPORTER: at("e2e/support/failedTestsReporter.ts"),
      },
    },
  );
  rmSync(output, { recursive: true, force: true });
  const lines = done.stdout.split("\n").filter((l) => l.startsWith("::error"));
  return { code: done.status, lines, text: done.stdout + done.stderr };
}

const unescape = (s) => s.replaceAll("%0D", "\r").replaceAll("%0A", "\n").replaceAll("%25", "%");
const payload = (line) => {
  const prefix = "::error title=helio-e2e-failed::";
  assert.ok(line.startsWith(prefix), line.slice(0, 60));
  return JSON.parse(unescape(line.slice(prefix.length)));
};

export function reporterTests() {
  test("reporter: one command naming the failed test with its describe titles", () => {
    const out = planted("one");
    assert.equal(out.code, 1, out.text);
    assert.equal(out.lines.length, 1, out.text);
    assert.deepEqual(payload(out.lines[0]), {
      failed: 1,
      tests: [
        {
          file: "planted.pw.ts",
          title: "outer group › inner 100% group › planted failure :: with, marks",
        },
      ],
    });
    assert.ok(out.lines[0].includes("100%25"));
  });
  test("reporter: long lists stay under 3500, titles cut at 300, the count stays true", () => {
    const out = planted("many");
    assert.equal(out.lines.length, 1, out.text);
    assert.ok(Buffer.byteLength(out.lines[0]) < 3500, String(Buffer.byteLength(out.lines[0])));
    const data = payload(out.lines[0]);
    assert.equal(data.failed, 41);
    assert.ok(data.tests.length > 3 && data.tests.length < 41);
    assert.ok(data.tests.every((t) => t.title.length <= 300));
  });
  test("reporter: nothing when no test failed or tests are only listed", () => {
    for (const out of [planted("none"), planted("one", true)]) {
      assert.equal(out.code, 0, out.text);
      assert.deepEqual(out.lines, []);
    }
  });
  test("reporter: playwright.config.ts adds it to the CI reporters only", () => {
    const config = readFileSync(at("playwright.config.ts"), "utf8");
    const reporter = /reporter: process\.env\.CI\s*\?([\s\S]*?):\s*\[\["list"\]\],/.exec(config);
    assert.ok(reporter?.[1].includes("./e2e/support/failedTestsReporter.ts"));
    assert.equal(config.split("failedTestsReporter").length, 2);
  });
  test("reporter: what it writes is what the counting reads", async () => {
    const A = (await load("scripts/nightly/annotation.cjs")).default;
    const tests = [{ file: "a.spec.ts", title: "g › t" }];
    const read = A.parseAnnotations([
      { title: "other", message: "not ours" },
      { title: "helio-e2e-failed", message: A.messageFor(tests) },
    ]);
    assert.deepEqual(read, { failed: 1, tests });
    assert.equal(A.parseAnnotations([{ title: "other", message: "x" }]), null);
  });
}
