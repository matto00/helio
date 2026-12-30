// Edits one rule out of a scratch copy of the files under test at a time and runs every case against the copy
// (NIGHTLY_ROOT). Each mutation must turn its named case red. The working tree is never edited.
import { spawnSync } from "node:child_process";
import { cpSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { MORE_MUTATIONS } from "./mutations-2.mjs";
import { MUTATIONS as FIRST_MUTATIONS } from "./mutations.mjs";
import { REPO_ROOT } from "./subject.mjs";

const COPIED = [
  "scripts/nightly",
  "scripts/release/require-rc.mjs",
  "scripts/release/cut-release.sh",
  "scripts/ci-main-reuse",
  "scripts/ci-select",
  "scripts/e2e-shard/partition.mjs",
  ".github/workflows",
  "e2e/support/failedTestsReporter.ts",
  "playwright.config.ts",
];

// A case is named "<area>: ..."; `decide` cases live in results-cases.mjs.
const caseFile = (area) => (area === "decide" ? "results" : area);

const MUTATIONS = [...FIRST_MUTATIONS, ...MORE_MUTATIONS];

export async function mutate() {
  const root = mkdtempSync(join(tmpdir(), "nightly-mutate-"));
  let bad = 0;
  try {
    for (const path of COPIED) cpSync(join(REPO_ROOT, path), join(root, path), { recursive: true });
    for (const [rule, file, from, to, expected] of MUTATIONS) {
      const path = join(root, file);
      const original = readFileSync(path, "utf8");
      if (!original.includes(from)) {
        console.log(`!! ${rule}: the text to edit is not in ${file}`);
        bad += 1;
        continue;
      }
      writeFileSync(
        path,
        original.replace(from, () => to),
      );
      const done = spawnSync("node", [join(REPO_ROOT, "scripts/nightly.selftest.mjs")], {
        encoding: "utf8",
        env: {
          ...process.env,
          NIGHTLY_ROOT: root,
          NIGHTLY_CASES: caseFile(expected.split(":")[0]),
        },
        timeout: 300000,
      });
      writeFileSync(path, original);
      const red = done.stdout.split("\n").filter((l) => l.startsWith("FAIL "));
      const caught = red.some((l) => l.startsWith(`FAIL ${expected}`));
      if (!caught) bad += 1;
      console.log(`${caught ? "" : "!! "}${rule} (${file}): ${red.length} red`);
      console.log(`   - ${JSON.stringify(from.slice(0, 90))}`);
      console.log(`   + ${JSON.stringify(to.slice(0, 90))}`);
      const shown =
        red.find((l) => l.startsWith(`FAIL ${expected}`)) ?? red[0] ?? "no case went red";
      console.log(`   ${shown.slice(0, 200)}`);
    }
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
  console.log(`mutation: ${MUTATIONS.length - bad} of ${MUTATIONS.length} rules are shown red`);
  return bad ? 1 : 0;
}
