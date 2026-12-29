// End to end: a planted failure's real reporter line, through gather, into the ticket step as the runner has it (a
// folder with scripts/nightly and nothing else), against a fake Linear: a ticket, then a comment, then nothing.
import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import { cpSync, mkdirSync, mkdtempSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { promisify } from "node:util";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { job, REPO, run, withGitHub } from "./fake-github.mjs";
import { KEY, withLinear } from "./fake-linear.mjs";
import { at, load } from "./subject.mjs";

const WRAPPER = `import { main } from "./scripts/nightly/tickets.mjs";
process.exit(await main({ env: process.env, endpoint: process.argv[2] }));
`;

export function proofTests() {
  test("proof: planted failure gives a ticket, then a comment, then nothing", async () => {
    const A = (await load("scripts/nightly/annotation.cjs")).default;
    const G = await load("scripts/nightly/gather.mjs");
    const dir = mkdtempSync(join(tmpdir(), "nightly-proof-"));
    mkdirSync(join(dir, "scripts"));
    cpSync(at("scripts/nightly"), join(dir, "scripts/nightly"), { recursive: true });
    writeFileSync(join(dir, "wrapper.mjs"), WRAPPER);
    assert.deepEqual(readdirSync(join(dir, "scripts")), ["nightly"]);
    const message = A.messageFor([
      { file: "planted.pw.ts", title: "outer › planted failure here" },
    ]);
    const night = (id, day) =>
      run(
        id,
        [[job(id * 10, "sweep (1)", "failure"), job(id * 10 + 1, "nightly-result", "failure")]],
        {
          created_at: `2026-12-${day}T03:37:00Z`,
          status: "in_progress",
        },
      );
    try {
      await withLinear({}, async (endpoint, world) => {
        const step = async (id, day) => {
          const env = {
            NIGHTLY_OUT: join(dir, `out-${id}`),
            GITHUB_REPOSITORY: REPO,
            GITHUB_RUN_ID: String(id),
          };
          await withGitHub(
            {
              runs: [night(id, day)],
              annotations: { [id * 10]: [{ title: A.TITLE, message }] },
            },
            (client) => G.main({ mode: "red", env, client, log: () => {} }),
          );
          await promisify(execFile)("node", [join(dir, "wrapper.mjs"), endpoint], {
            cwd: dir,
            env: {
              PATH: process.env.PATH,
              ...env,
              NIGHTLY_RESULT: "failure",
              LINEAR_CI_API_KEY: KEY,
            },
          });
          return [world.created.length, world.comments.length];
        };
        assert.deepEqual(await step(1, 27), [1, 0]);
        assert.deepEqual(await step(2, 28), [1, 1]);
        assert.deepEqual(await step(2, 28), [1, 1]);
        assert.ok(world.created[0].description.includes("outer › planted failure here"));
      });
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });
}
