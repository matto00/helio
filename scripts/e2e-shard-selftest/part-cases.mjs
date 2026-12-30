// HEL-2334: a chosen part of the suite (the `e2e-part` job) is sharded like the whole suite.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { join } from "node:path";

import {
  choosePart,
  partFromEnv,
  partition,
  resolveWeights,
  verifyExactlyOnce,
} from "../e2e-shard.mjs";
import { here, test } from "./harness.mjs";

const discovered = ["a.spec.ts", "b.spec.ts", "c.spec.ts", "d.spec.ts"];

test("part: no part means every discovered file", () => {
  assert.deepEqual(choosePart(discovered, null), { files: discovered, undiscovered: [] });
});

test("part: only chosen and discovered files run, each in exactly one group", () => {
  const { files, undiscovered } = choosePart(discovered, ["c.spec.ts", "a.spec.ts", "q.spec.ts"]);
  assert.deepEqual(files, ["a.spec.ts", "c.spec.ts"]);
  assert.deepEqual(undiscovered, ["q.spec.ts"]);
  const legs = partition(files, resolveWeights(files, new Map()).weights, 2);
  verifyExactlyOnce(files, legs);
  assert.deepEqual(legs.flatMap((l) => l.files).sort(), files);
});

test("part: a part with no discovered file is refused", () => {
  assert.throws(() => choosePart(discovered, ["q.spec.ts"]), /no file of the part.*q\.spec\.ts/);
});

test("part: the files come from E2E_PART_FILES", () => {
  assert.equal(partFromEnv({}), null);
  assert.equal(partFromEnv({ E2E_PART_FILES: "", GITHUB_JOB: "e2e" }), null);
  assert.deepEqual(partFromEnv({ E2E_PART_FILES: '["a.spec.ts"]' }), ["a.spec.ts"]);
});

// With no PATH there is no `npx`: this case can't start Playwright, whatever the command does.
test("part: the plan command reads E2E_PART_FILES, and names a bad list", () => {
  const r = spawnSync(process.execPath, [join(here, "e2e-shard.mjs"), "plan", "2"], {
    encoding: "utf8",
    env: { PATH: "", E2E_PART_FILES: "a.spec.ts" },
  });
  assert.notEqual(r.status, 0);
  assert.match(r.stderr, /E2E_PART_FILES is not a list of spec files: "a\.spec\.ts"/);
});

test("part: the part job never falls back to the whole suite", () => {
  assert.throws(() => partFromEnv({ GITHUB_JOB: "e2e-part" }), /E2E_PART_FILES/);
  assert.throws(() => partFromEnv({ E2E_PART_FILES: "[]" }), /E2E_PART_FILES/);
  assert.throws(() => partFromEnv({ E2E_PART_FILES: "a.spec.ts" }), /E2E_PART_FILES/);
});
