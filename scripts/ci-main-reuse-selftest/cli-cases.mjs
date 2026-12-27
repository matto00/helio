// The CLI's promises to the workflow: `decide` and `probe` exit 0 with a reason whatever happens; `verdict` exits
// non-zero when red. No case here reaches the network.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { test } from "./harness.mjs";

const CLI = fileURLToPath(new URL("../ci-main-reuse.mjs", import.meta.url));

function cli(command, env) {
  const dir = mkdtempSync(join(tmpdir(), "ci-main-reuse-"));
  try {
    const out = join(dir, "output");
    const summary = join(dir, "summary");
    const r = spawnSync(process.execPath, [CLI, command], {
      encoding: "utf8",
      env: { PATH: process.env.PATH, GITHUB_OUTPUT: out, GITHUB_STEP_SUMMARY: summary, ...env },
    });
    const read = (f) => {
      try {
        return readFileSync(f, "utf8");
      } catch {
        return "";
      }
    };
    return {
      status: r.status,
      log: r.stdout + r.stderr,
      output: read(out),
      summary: read(summary),
    };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

export function cliTests() {
  test("cli: decide with the switch off exits 0 and writes reuse=false", () => {
    const r = cli("decide", { HELIO_CI_REUSE: "off" });
    assert.equal(r.status, 0, r.log);
    assert.match(r.output, /^reuse=false$/m);
    assert.match(r.summary, /switched off/);
  });

  test("cli: decide with nothing set exits 0 with a reason", () => {
    const r = cli("decide", {});
    assert.equal(r.status, 0, r.log);
    assert.match(r.output, /^reuse=false$/m);
    assert.match(r.log, /answer: full -- R2/);
  });

  test("cli: probe without a commit exits 0 with a reason", () => {
    const r = cli("probe", {});
    assert.equal(r.status, 0, r.log);
    assert.match(r.log, /answer: full -- .*commit/);
  });

  test("cli: verdict exits non-zero on a red answer and on unreadable input", () => {
    assert.equal(cli("verdict", { NEEDS_JSON: "{}" }).status, 1);
    assert.equal(cli("verdict", { NEEDS_JSON: "not json" }).status, 1);
  });

  test("cli: an unknown command exits non-zero", () => {
    assert.notEqual(cli("nope", {}).status, 0);
  });
}
