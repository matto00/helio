// Shared setup for the userCleanup selftest case groups: the (possibly mutated) core and db modules, the counters, the
// record/refuses helpers and the two recorded users. `HEL1301_CORE_PATH` points the test at a mutated copy of the core
// (used by the mutation proof in the change's measurements.md); unset = the real module.

import { dirname, join, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

// The directory of e2e/support/userCleanup.selftest.mjs (one level above this harness directory).
export const here = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const corePath = process.env.HEL1301_CORE_PATH
  ? resolve(process.env.HEL1301_CORE_PATH)
  : join(here, "userCleanupCore.cjs");
const imported = await import(pathToFileURL(corePath).href);
export const core = imported.default ?? imported;
const dbPath = process.env.HEL1301_DB_PATH
  ? resolve(process.env.HEL1301_DB_PATH)
  : join(here, "db.cjs");
const dbImported = await import(pathToFileURL(dbPath).href);
export const db = dbImported.default ?? dbImported;
export const { buildUserDeleteSql, readRegistryDir, SYSTEM_USER_ID, BLOCKING_OWNED_TABLES } = core;

export const counts = { passed: 0, failed: 0 };
export function record(name, ok, detail) {
  if (ok) {
    counts.passed++;
    console.log(`  ok - ${name}`);
  } else {
    counts.failed++;
    console.error(`  FAIL - ${name}${detail ? `: ${detail}` : ""}`);
  }
}
export function refuses(name, records, messagePart) {
  try {
    buildUserDeleteSql(records);
    record(name, false, "expected a throw, got SQL");
  } catch (e) {
    const msg = String(e && e.message);
    record(name, msg.includes(messagePart), `threw "${msg}", expected it to name "${messagePart}"`);
  }
}

export const A = {
  id: "11111111-1111-4111-8111-111111111111",
  email: "hel1301-a-1-2@example.test",
};
export const B = { id: "22222222-2222-4222-8222-222222222222", email: "hel1301-b-3-4@example.com" };
