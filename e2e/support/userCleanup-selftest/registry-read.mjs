import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { record, A, B, buildUserDeleteSql, readRegistryDir } from "./harness.mjs";

// --- a run reads only its own registry directory ----------------------------------------------
const root = mkdtempSync(join(tmpdir(), "hel1301-selftest-"));
try {
  const runDir = join(root, "run-current");
  const siblingDir = join(root, "run-sibling");
  mkdirSync(runDir);
  mkdirSync(siblingDir);
  const SIBLING = { id: "33333333-3333-4333-8333-333333333333", email: "sibling@example.test" };
  writeFileSync(join(runDir, "1.jsonl"), `${JSON.stringify(A)}\n`);
  writeFileSync(join(runDir, "2.jsonl"), `${JSON.stringify(B)}\n`);
  writeFileSync(join(siblingDir, "9.jsonl"), `${JSON.stringify(SIBLING)}\n`);
  const recs = readRegistryDir(runDir);
  const built = buildUserDeleteSql(recs);
  record("registry read returns both of this run's records", recs.length === 2);
  record(
    "a sibling run directory's id never reaches the SQL",
    !built.includes(SIBLING.id) && !built.includes(SIBLING.email),
  );
} finally {
  rmSync(root, { recursive: true, force: true });
}
