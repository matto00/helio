// HEL-2049 — live red/green probe for the e2e database guard (not a spec; run by hand, output kept as evidence).
//
//   node e2e/support/dbGuardProbe.mjs <path-to-db.cjs> <old|new> <backend db name> <other db name>
//
// Needs a backend under test on the first database (BACKEND_PORT) and a second throwaway database on the same server. It registers one user through the backend, then runs a seed-shaped write
// through the given `db.cjs` `psql` in three cases and reports which database each write reached:
//   1. DATABASE_URL / E2E_DATABASE_URL unset      (old helper: silently falls back to its backend/.env)
//   2. DATABASE_URL = the OTHER database           (a stale export in the shell)
//   3. DATABASE_URL = the lane database            (the backend's own)
// `old` calls psql(sql, label) (main's helper); `new` calls psql(sql, { label, anchorUserId }) (the guarded helper).
// The module path is a parameter so the red run can use a scratch copy of main's db.cjs beside a fixture
// backend/.env (the worktree's real backend/.env must never be reached). Only database names and counts are printed.

import { execFileSync } from "node:child_process";
import { createRequire } from "node:module";
import { resolve } from "node:path";

const [dbPath, form] = process.argv.slice(2);
if (!dbPath || !["old", "new"].includes(form ?? "")) {
  console.error(
    "usage: node dbGuardProbe.mjs <path-to-db.cjs> <old|new> <backend db name> <other db name>",
  );
  process.exit(2);
}
const LANE = process.argv[4];
const OTHER = process.argv[5];
if (!LANE || !OTHER) {
  console.error(
    "usage: node dbGuardProbe.mjs <path-to-db.cjs> <old|new> <backend db name> <other db name>",
  );
  process.exit(2);
}
const BACKEND = `http://localhost:${process.env.BACKEND_PORT ?? "10388"}`;
const require = createRequire(import.meta.url);
const { psql } = require(resolve(dbPath));
const { buildUserDeleteSql } = require("./userCleanupCore.cjs");

/** Admin query on a named database; independent of the helper under test. */
function admin(db, sql) {
  return execFileSync("psql", ["-X", "-q", "-At", "-v", "ON_ERROR_STOP=1", "-h", "localhost", db], {
    input: sql,
    encoding: "utf8",
  }).trim();
}
const marker = "CREATE TABLE IF NOT EXISTS e2e_guard_probe (db text NOT NULL, note text NOT NULL);";
admin(LANE, marker);
admin(OTHER, `CREATE TABLE IF NOT EXISTS users (id uuid PRIMARY KEY); ${marker}`);
admin(LANE, "TRUNCATE e2e_guard_probe;");
admin(OTHER, "TRUNCATE e2e_guard_probe;");

const email = `hel2049-probe-${Date.now()}@example.test`;
const registerUrl = `${BACKEND}/api/auth/register`; // e2e-user-cleanup: reviewed — deleted by exact id below
const res = await fetch(registerUrl, {
  method: "POST",
  headers: { "content-type": "application/json", "X-Helio-Requested-With": "1" },
  body: JSON.stringify({ email, password: "correcthorsebattery1", displayName: "HEL-2049 probe" }),
});
if (res.status !== 201) throw new Error(`register failed: ${res.status}`);
const user = (await res.json()).user;
console.log(
  `backend registered a user; present in ${LANE}: ${admin(LANE, `SELECT count(*) FROM users WHERE id = '${user.id}';`)}, present in ${OTHER}: ${admin(OTHER, `SELECT count(*) FROM users WHERE id = '${user.id}';`)}`,
);

const counts = () =>
  `rows ${LANE}=${admin(LANE, "SELECT count(*) FROM e2e_guard_probe;")} ${OTHER}=${admin(OTHER, "SELECT count(*) FROM e2e_guard_probe;")}`;

function runCase(name, env) {
  for (const k of ["DATABASE_URL", "E2E_DATABASE_URL"]) delete process.env[k];
  Object.assign(process.env, env, { DB_USER: process.env.USER });
  const sql = `INSERT INTO e2e_guard_probe (db, note) VALUES (current_database(), '${name}');`;
  let outcome;
  try {
    if (form === "old") psql(sql, "probe");
    else psql(sql, { label: "probe", anchorUserId: user.id });
    outcome = `WROTE into ${admin(LANE, `SELECT count(*) FROM e2e_guard_probe WHERE note = '${name}';`) === "1" ? LANE : OTHER}`;
  } catch (e) {
    outcome = `REFUSED (${String(e.message).split("\n")[0].slice(0, 160)})`;
  }
  console.log(`case ${name}: ${outcome}; ${counts()}`);
}

console.log(`helper form: ${form}; ${counts()}`);
runCase("1-url-unset", {});
runCase("2-url-other-db", { DATABASE_URL: `jdbc:postgresql://localhost:5432/${OTHER}` });
runCase("3-url-lane-db", { DATABASE_URL: `jdbc:postgresql://localhost:5432/${LANE}` });

admin(LANE, buildUserDeleteSql([{ id: user.id, email: user.email }]));
console.log(`probe user deleted by exact id from ${LANE}`);
