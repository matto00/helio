#!/usr/bin/env node
// HEL-2129 self-test for e2e/support/dbGuardProbe.mjs: a run of the probe, on success and on failure, leaves each
// database holding exactly the tables it held before, and never drops a table it did not create.
//
//   E2E_PROBE_BACKEND_DB=<lane db> E2E_PROBE_OTHER_DB=<throwaway db> [BACKEND_PORT=<backend on the lane db>] \
//     node e2e/support/dbGuardProbe.selftest.mjs
//
// Both databases must be throwaway lane databases on the local server (never a shared one). Unset names = SKIPPED, exit 0.
// Case 3 (success) needs a backend serving E2E_PROBE_BACKEND_DB on the explicit BACKEND_PORT, else it is reported SKIPPED.
// Only database and table names (and counts) are printed.

import { execFileSync, spawnSync } from "node:child_process";
import { createRequire } from "node:module";
import { createServer } from "node:net";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const probePath = join(here, "dbGuardProbe.mjs");
const dbModule = join(here, "db.cjs");
const { buildUserDeleteSql } = createRequire(import.meta.url)("./userCleanupCore.cjs");

const LANE = process.env.E2E_PROBE_BACKEND_DB;
const OTHER = process.env.E2E_PROBE_OTHER_DB;
if (!LANE || !OTHER) {
  console.log("SKIPPED: E2E_PROBE_BACKEND_DB / E2E_PROBE_OTHER_DB not set");
  process.exit(0);
}
if (LANE === OTHER) {
  console.error(
    "FAIL: E2E_PROBE_BACKEND_DB and E2E_PROBE_OTHER_DB must be two different databases",
  );
  process.exit(1);
}

/** Admin query on a named database, independent of the probe under test. */
function admin(db, sql) {
  return execFileSync("psql", ["-X", "-q", "-At", "-v", "ON_ERROR_STOP=1", "-h", "localhost", db], {
    input: sql,
    encoding: "utf8",
  }).trim();
}
const tables = (db) =>
  admin(db, "SELECT tablename FROM pg_tables WHERE schemaname = 'public' ORDER BY 1;")
    .split("\n")
    .filter(Boolean);
const exists = (db, table) =>
  admin(db, `SELECT to_regclass('public.${table}') IS NOT NULL;`) === "t";

/** Every table the probe may create, as [database, table]. */
const PROBE_TABLES = [
  [LANE, "e2e_guard_probe"],
  [OTHER, "e2e_guard_probe"],
  [OTHER, "users"],
];

let failed = 0;
let passed = 0;
let skipped = 0;
function verdict(name, ok, detail) {
  if (ok) {
    passed++;
    console.log(`  ok - ${name}`);
  } else {
    failed++;
    console.error(`  FAIL - ${name}${detail ? `: ${detail}` : ""}`);
  }
}

/** Users the probe registers (its `hel2049-probe-` email prefix), as {id, email}; emails are never printed. */
function probeUserIds() {
  return admin(LANE, "SELECT id || ' ' || email FROM users WHERE email LIKE 'hel2049-probe-%';")
    .split("\n")
    .filter(Boolean)
    .map((l) => {
      const [id, email] = l.split(" ");
      return { id, email };
    });
}

function requireCleanStart(caseName) {
  for (const [db, table] of PROBE_TABLES) {
    if (exists(db, table)) {
      console.error(`FAIL: ${caseName}: leftover ${table} in ${db}; drop it before running`);
      process.exit(1);
    }
  }
}

function snapshot() {
  return { [LANE]: tables(LANE), [OTHER]: tables(OTHER) };
}

function diff(before, after) {
  const parts = [];
  for (const db of [LANE, OTHER]) {
    const added = after[db].filter((t) => !before[db].includes(t));
    const removed = before[db].filter((t) => !after[db].includes(t));
    if (added.length) parts.push(`${db} gained ${added.join(",")}`);
    if (removed.length) parts.push(`${db} lost ${removed.join(",")}`);
  }
  return parts.join("; ");
}

/** Drop, by exact name, only the probe tables this case's probe run leaked (absent before, present after). */
function restoreLeaks(caseNo, before, after) {
  for (const [db, table] of PROBE_TABLES) {
    if (!before[db].includes(table) && after[db].includes(table)) {
      admin(db, `DROP TABLE IF EXISTS public.${table};`);
      console.log(`case ${caseNo}: removed leaked ${table} from ${db}`);
    }
  }
}

function runProbe(port) {
  const r = spawnSync("node", [probePath, dbModule, "new", LANE, OTHER], {
    env: { ...process.env, BACKEND_PORT: String(port) },
    encoding: "utf8",
  });
  return { status: r.status, stdout: r.stdout ?? "" };
}

function unusedPort() {
  return new Promise((resolvePort, reject) => {
    const server = createServer();
    server.once("error", reject);
    server.listen(0, "127.0.0.1", () => {
      const { port } = server.address();
      server.close(() => resolvePort(port));
    });
  });
}

console.log(`dbGuardProbe self-test: backend db ${LANE}, other db ${OTHER}`);

// Case 1: a register call that cannot connect, after the tables were created.
{
  requireCleanStart("case 1");
  const port = await unusedPort();
  const before = snapshot();
  const run = runProbe(port);
  const after = snapshot();
  verdict("case 1 probe exits non-zero when registration fails", run.status !== 0);
  verdict(
    "case 1 failure leaves both databases' tables unchanged",
    !diff(before, after),
    diff(before, after),
  );
  restoreLeaks(1, before, after);
}

// Case 2: a real `users` table already in the other database is never dropped, even on the failure path.
{
  requireCleanStart("case 2");
  const port = await unusedPort();
  admin(OTHER, "CREATE TABLE public.users (id uuid PRIMARY KEY);");
  try {
    admin(OTHER, "INSERT INTO public.users (id) VALUES ('22222222-2222-4222-8222-222222222222');");
    const before = snapshot();
    runProbe(port);
    const after = snapshot();
    verdict("case 2 pre-existing users survives", exists(OTHER, "users"));
    if (exists(OTHER, "users")) {
      verdict(
        "case 2 pre-existing users keeps its row",
        admin(OTHER, "SELECT count(*) FROM public.users;") === "1",
      );
    }
    verdict(
      "case 2 e2e_guard_probe is gone from both databases",
      !exists(LANE, "e2e_guard_probe") && !exists(OTHER, "e2e_guard_probe"),
    );
    verdict("case 2 table sets unchanged", !diff(before, after), diff(before, after));
    restoreLeaks(2, before, after);
  } finally {
    admin(OTHER, "DROP TABLE IF EXISTS public.users;");
  }
}

// Case 3: a successful run against the backend on an explicit port.
{
  requireCleanStart("case 3");
  const port = process.env.BACKEND_PORT;
  let healthy = false;
  if (port) {
    try {
      healthy = (await fetch(`http://localhost:${port}/health`)).ok;
    } catch {
      healthy = false;
    }
  }
  if (!port) {
    skipped++;
    console.log("case 3 SKIPPED (BACKEND_PORT not set)");
  } else if (!healthy) {
    skipped++;
    console.log("case 3 SKIPPED (no backend on BACKEND_PORT)");
  } else {
    const before = snapshot();
    const usersBefore = probeUserIds();
    const run = runProbe(port);
    const after = snapshot();
    const leakedUsers = probeUserIds().filter((u) => !usersBefore.some((b) => b.id === u.id));
    verdict(
      `case 3 probe user is deleted from ${LANE}`,
      leakedUsers.length === 0,
      `${leakedUsers.length} probe user(s) left in ${LANE}`,
    );
    if (leakedUsers.length) admin(LANE, buildUserDeleteSql(leakedUsers));
    verdict("case 3 probe exits zero", run.status === 0);
    verdict(
      `case 3 registered user is present in ${LANE}`,
      run.stdout.includes(`present in ${LANE}: 1`),
    );
    verdict(
      "case 3 success leaves both databases' tables unchanged",
      !diff(before, after),
      diff(before, after),
    );
    restoreLeaks(3, before, after);
  }
}

console.log(`${passed} passed, ${failed} failed, ${skipped} skipped`);
process.exit(failed ? 1 : 0);
