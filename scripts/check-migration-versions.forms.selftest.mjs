#!/usr/bin/env node
// HEL-1996: selftest for the name-form rules of check-migration-versions.mjs. Flyway 10.20.1 runs more than the SQL
// resolver (CompositeMigrationResolver lines 69-78: versioned script migrations, baseline B migrations, plugins), so the
// check allow-lists V...sql, R__...sql and B...sql and fails on anything else under the migration directory. Each case
// drives the real CLI as a subprocess (assertions on message text, never on the exit code alone); the expected Flyway
// behaviour is recorded in evidence/flyway-name-forms-probe.txt (real CompositeMigrationResolver, flyway-core 10.20.1).
import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { findClashes } from "./check-migration-versions.mjs";

const script = join(dirname(fileURLToPath(import.meta.url)), "check-migration-versions.mjs");
const DIR = "backend/src/main/resources/db/migration";

let failed = 0;
function expect(name, ok, detail) {
  console.log(`${ok ? "PASS" : "FAIL"} ${name}${ok ? "" : ` -- ${detail}`}`);
  if (!ok) failed++;
}
const has = (text, ...parts) => parts.every((p) => text.includes(p));

function cli(root) {
  const env = { ...process.env };
  for (const k of ["GIT_DIR", "GIT_INDEX_FILE", "GIT_WORK_TREE", "GIT_PREFIX"]) delete env[k];
  const r = spawnSync(process.execPath, [script, "--root", root], { env, encoding: "utf8" });
  return { code: r.status, out: `${r.stdout}${r.stderr}` };
}
function tree(scratch, label, names) {
  const root = join(scratch, label);
  for (const n of names) {
    mkdirSync(dirname(join(root, DIR, n)), { recursive: true });
    writeFileSync(join(root, DIR, n), "-- test\n");
  }
  return root;
}

expect(
  "pure: B155 clashes with B155",
  findClashes(["B155__a.sql", "B155__b.sql"]).length === 1,
  "no clash",
);
expect(
  "pure: V155 and B155 do not clash (separate version spaces)",
  findClashes(["V155__a.sql", "B155__b.sql"]).length === 0,
  "clash",
);

const scratch = mkdtempSync(join(tmpdir(), "hel1996-forms-"));
try {
  // Flyway resolves each of these as a versioned SCRIPT migration and refuses to start: "more than one migration with version 155".
  for (const [label, other] of [
    ["script .sh", "V155__b.sh"],
    ["no extension", "V155__b"],
    ["upper-case .PY", "V155__b.PY"],
  ]) {
    const r = cli(tree(scratch, label.replace(/\W/g, "_"), ["V1__init.sql", "V155__a.sql", other]));
    expect(
      `cli: V155__a.sql + ${other} (${label}) is red, naming the unrecognised file`,
      r.code !== 0 && has(r.out, other, "nrecognised"),
      r.out,
    );
  }
  const bb = cli(tree(scratch, "bb", ["V1__init.sql", "B155__a.sql", "B155__b.sql"]));
  expect(
    "cli: B155 + B155 is red (baseline clash), naming both files",
    bb.code !== 0 && has(bb.out, "B155__a.sql", "B155__b.sql", "baseline"),
    bb.out,
  );
  const bv = cli(tree(scratch, "bv", ["V1__init.sql", "V155__a.sql", "B155__b.sql"]));
  expect("cli: V155 + B155 passes (control)", bv.code === 0, bv.out);

  const readme = cli(tree(scratch, "readme", ["V1__init.sql", "README.md"]));
  expect(
    "cli: an unrecognised file (README.md) fails and the message names it",
    readme.code !== 0 && has(readme.out, "README.md", "nrecognised"),
    readme.out,
  );
  // Flyway refuses a repeatable pair with the same description ("more than one repeatable migration with description a"),
  // case-insensitive suffix and `_`/space equivalent, across subdirectories. Description clashes are not checked yet, so
  // every R__ file fails closed as unsupported (owner ruling; design.md D2).
  for (const [label, names] of [
    ["a single R__ file", ["R__views.sql"]],
    ["R__a.sql + R__a.SQL", ["R__a.sql", "R__a.SQL"]],
    ["the same R__a.sql in two subdirectories", ["s1/R__a.sql", "s2/R__a.sql"]],
    ["R__a_b.sql + 'R__a b.sql'", ["R__a_b.sql", "R__a b.sql"]],
  ]) {
    const r = cli(tree(scratch, `rep_${label.replace(/\W/g, "_")}`, ["V1__init.sql", ...names]));
    const file = names[0].split("/").pop();
    expect(
      `cli: ${label} fails, naming the unsupported repeatable file`,
      r.code !== 0 && has(r.out, file, "nrecognised", "repeatable (R__)", "not supported"),
      r.out,
    );
  }
  const lower = cli(tree(scratch, "lower", ["V1__init.sql", "v2__b.sql"]));
  expect(
    "cli: a lower-case v name is unrecognised and named",
    lower.code !== 0 && has(lower.out, "v2__b.sql"),
    lower.out,
  );
} finally {
  rmSync(scratch, { recursive: true, force: true });
}

if (failed > 0) {
  console.error(`${failed} check(s) failed`);
  process.exit(1);
}
console.log("check-migration-versions forms selftest passed");
