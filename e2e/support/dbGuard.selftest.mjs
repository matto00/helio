#!/usr/bin/env node
// HEL-2049 self-test for e2e/support/db.cjs: the helpers take their connection from the process environment only,
// refuse before spawning psql when no URL is set, anchor every test-scoped call to a backend-registered user, and never
// put the URL, user, password or host in a refusal. Most cases inject an `exec` spy, so no psql is ever spawned; the
// two database-backed cases run only when `DATABASE_URL` is exported (the lane database) and are skipped otherwise.
//
// `HEL2049_DB_PATH` points the test at a mutated copy of db.cjs (the mutation proof in the change's evidence); unset =
// the real module. A mutated copy that restores a `backend/.env` fallback must sit beside a fixture backend/.env of its
// own (never the worktree's real one): every case here that could reach the fallback uses the `exec` spy.

import { copyFileSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const dbPath = process.env.HEL2049_DB_PATH
  ? resolve(process.env.HEL2049_DB_PATH)
  : join(here, "db.cjs");
const require = createRequire(import.meta.url);

// E2E_DB_GUARD_SELFTEST_STRICT=1 (CI): every skip is a failure. Unset = a skip stays a skip; any other value is a usage error.
const STRICT_RAW = process.env.E2E_DB_GUARD_SELFTEST_STRICT;
if (STRICT_RAW !== undefined && STRICT_RAW !== "1") {
  console.error("FAIL: E2E_DB_GUARD_SELFTEST_STRICT must be unset or exactly 1");
  process.exit(2);
}
const STRICT = STRICT_RAW === "1";

let passed = 0;
let failed = 0;
let skipped = 0;
/** A skip: counted and printed normally, a failure in strict mode. */
function skip(name, reason) {
  if (STRICT) {
    failed++;
    console.error(`  FAIL - ${name}: strict mode: ${reason}`);
    return;
  }
  skipped++;
  console.log(`  skip - ${name} (${reason})`);
}
function record(name, ok, detail) {
  if (ok) {
    passed++;
    console.log(`  ok - ${name}`);
  } else {
    failed++;
    console.error(`  FAIL - ${name}${detail ? `: ${detail}` : ""}`);
  }
}

const SENTINEL = {
  user: "hel2049sentineluser",
  password: "hel2049sentinelpassword",
  host: "hel2049sentinel.invalid",
  db: "hel2049sentineldb",
};
const SENTINEL_URL = `postgresql://${SENTINEL.user}:${SENTINEL.password}@${SENTINEL.host}:5432/${SENTINEL.db}`;
const UUID = "11111111-1111-4111-8111-111111111111";

const REAL_URL_KEYS = ["DATABASE_URL", "E2E_DATABASE_URL", "DB_USER", "DB_PASSWORD"];
const realEnv = Object.fromEntries(REAL_URL_KEYS.map((k) => [k, process.env[k]]));
function setEnv(values) {
  for (const k of REAL_URL_KEYS) delete process.env[k];
  for (const [k, v] of Object.entries(values)) if (v !== undefined) process.env[k] = v;
}

/** An `exec` seam that records every spawn instead of running anything. */
function spy(behaviour = () => "") {
  const calls = [];
  const exec = (cmd, args, opts) => {
    calls.push({ cmd, url: args[args.length - 1], input: opts.input });
    return behaviour(cmd, args, opts);
  };
  return { exec, calls };
}
function attempt(fn) {
  try {
    fn();
    return { message: "" };
  } catch (e) {
    return { message: String(e?.message ?? e) };
  }
}
const leaks = (text, parts) => parts.filter((p) => p && text.includes(p));

const db = require(dbPath);

// --- no URL: refuse before psql is spawned -------------------------------------------------------
setEnv({ DB_USER: SENTINEL.user, DB_PASSWORD: SENTINEL.password });
{
  const s = spy();
  const r = attempt(() => db.psql("SELECT 1;", { label: "t", anchorUserId: UUID, exec: s.exec }));
  record("URL unset: the call throws", r.message !== "", r.message);
  record("URL unset: psql is never spawned", s.calls.length === 0, `${s.calls.length} spawn(s)`);
  record(
    "URL unset: the message tells the reader what to export",
    r.message.includes("DATABASE_URL") && r.message.includes("E2E_DATABASE_URL"),
    r.message,
  );
  record(
    "URL unset: the message carries no user or password",
    leaks(r.message, [SENTINEL.user, SENTINEL.password]).length === 0,
    r.message,
  );
  const u = spy();
  const r2 = attempt(() =>
    db.psql("SELECT 1;", { label: "t", unanchored: "selftest", exec: u.exec }),
  );
  record(
    "URL unset: an unanchored call refuses too",
    r2.message !== "" && u.calls.length === 0,
    r2.message,
  );
}

// --- backend/.env present but ignored -------------------------------------------------------------
{
  const root = mkdtempSync(join(tmpdir(), "hel2049-env-"));
  try {
    mkdirSync(join(root, "e2e/support"), { recursive: true });
    mkdirSync(join(root, "backend"), { recursive: true });
    copyFileSync(dbPath, join(root, "e2e/support/db.cjs"));
    writeFileSync(
      join(root, "backend/.env"),
      `DATABASE_URL=jdbc:${SENTINEL_URL}\nDB_USER=${SENTINEL.user}\nDB_PASSWORD=${SENTINEL.password}\n`,
    );
    const copy = require(join(root, "e2e/support/db.cjs"));
    setEnv({});
    const s = spy();
    const r = attempt(() =>
      copy.psql("SELECT 1;", { label: "t", anchorUserId: UUID, exec: s.exec }),
    );
    record(
      "backend/.env names a database but the helper refuses and spawns nothing",
      r.message !== "" && s.calls.length === 0,
      `${s.calls.length} spawn(s): ${s.calls.map((c) => (c.url === `${SENTINEL_URL}` ? "env-file url" : "?")).join()}`,
    );
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
}

// --- E2E_DATABASE_URL wins -------------------------------------------------------------------------
{
  setEnv({
    DATABASE_URL: "jdbc:postgresql://a.invalid/dbplain",
    E2E_DATABASE_URL: "postgresql://b.invalid/dbexplicit",
  });
  const s = spy();
  attempt(() => db.psql("SELECT 1;", { label: "t", unanchored: "selftest", exec: s.exec }));
  record(
    "E2E_DATABASE_URL wins over DATABASE_URL",
    s.calls.length === 1 && s.calls[0].url === "postgresql://b.invalid/dbexplicit",
    JSON.stringify(s.calls.map((c) => c.url.replace(/\/\/.*@?/, "//<host>/"))),
  );
  setEnv({ DATABASE_URL: "jdbc:postgresql://a.invalid/dbplain" });
  const s2 = spy();
  attempt(() => db.psql("SELECT 1;", { label: "t", unanchored: "selftest", exec: s2.exec }));
  record(
    "DATABASE_URL is used (jdbc: stripped) when E2E_DATABASE_URL is unset",
    s2.calls.length === 1 && s2.calls[0].url === "postgresql://a.invalid/dbplain",
  );
}

// --- the anchor guard ----------------------------------------------------------------------------------
setEnv({ DATABASE_URL: `jdbc:${SENTINEL_URL}` });
{
  const s = spy();
  attempt(() =>
    db.psql("INSERT INTO t VALUES (1);", { label: "t", anchorUserId: UUID, exec: s.exec }),
  );
  const input = s.calls[0]?.input ?? "";
  record(
    "anchored: the guard runs in the same psql input, before the caller's SQL",
    s.calls.length === 1 &&
      input.includes(UUID) &&
      input.includes("RAISE EXCEPTION") &&
      input.indexOf("RAISE EXCEPTION") < input.indexOf("INSERT INTO t"),
    input.slice(0, 80),
  );
  const none = spy();
  const r = attempt(() => db.psql("SELECT 1;", { label: "t", exec: none.exec }));
  record(
    "a call with neither anchor nor unanchored declaration throws before spawning",
    r.message !== "" && none.calls.length === 0,
    r.message,
  );
  const both = spy();
  const r2 = attempt(() =>
    db.psql("SELECT 1;", { label: "t", anchorUserId: UUID, unanchored: "x", exec: both.exec }),
  );
  record(
    "a call with both throws before spawning",
    r2.message !== "" && both.calls.length === 0,
    r2.message,
  );
  const bad = spy();
  const r3 = attempt(() =>
    db.psql("SELECT 1;", { label: "t", anchorUserId: "x'; DROP TABLE users;--", exec: bad.exec }),
  );
  record(
    "a non-UUID anchor throws before spawning",
    r3.message !== "" && bad.calls.length === 0,
    r3.message,
  );
}

// --- a refusal (or any psql failure) never discloses connection details -------------------------------------
{
  const refusal = spy(() => {
    const err = new Error(`Command failed: psql ${SENTINEL_URL}`);
    err.stderr = `psql: ERROR:  ${db.FOREIGN_DB_MESSAGE}\nCONTEXT: ${SENTINEL_URL} as ${SENTINEL.user} (${SENTINEL.password}) on ${SENTINEL.host}`;
    err.status = 3;
    throw err;
  });
  const r = attempt(() =>
    db.psql("SELECT 1;", { label: "t", anchorUserId: UUID, exec: refusal.exec }),
  );
  record(
    "a foreign-database refusal is the fixed message",
    r.message === `t: ${db.FOREIGN_DB_MESSAGE}`,
    r.message,
  );
  record(
    "the refusal carries no URL, user, password or host",
    leaks(r.message, [SENTINEL_URL, SENTINEL.user, SENTINEL.password, SENTINEL.host, SENTINEL.db])
      .length === 0,
    r.message,
  );
  // A DB_USER that is a substring of the fixed message ("database") must not turn the refusal into the generic error.
  setEnv({ DATABASE_URL: `jdbc:${SENTINEL_URL}`, DB_USER: "database" });
  const substring = spy(() => {
    const err = new Error("Command failed");
    err.stderr = `psql: ERROR:  ${db.FOREIGN_DB_MESSAGE}`;
    throw err;
  });
  const rs = attempt(() =>
    db.psql("SELECT 1;", { label: "t", anchorUserId: UUID, exec: substring.exec }),
  );
  record(
    "a DB_USER inside the fixed message still yields the fixed refusal",
    rs.message === `t: ${db.FOREIGN_DB_MESSAGE}`,
    rs.message,
  );
  setEnv({ DATABASE_URL: `jdbc:${SENTINEL_URL}` });
  const other = spy(() => {
    const err = new Error(`Command failed: psql ${SENTINEL_URL}`);
    err.stderr = `psql: error: connection to ${SENTINEL.host} failed for ${SENTINEL.user} ${SENTINEL.password} ${SENTINEL_URL}`;
    throw err;
  });
  const r2 = attempt(() =>
    db.psql("SELECT 1;", { label: "t", anchorUserId: UUID, exec: other.exec }),
  );
  record(
    "any other psql failure is scrubbed of URL, user, password and host",
    r2.message !== "" &&
      leaks(r2.message, [
        SENTINEL_URL,
        SENTINEL.user,
        SENTINEL.password,
        SENTINEL.host,
        SENTINEL.db,
      ]).length === 0,
    r2.message,
  );
}

// --- database-backed: a foreign database refuses and stays unchanged -----------------------------------------
setEnv(realEnv);
if (!realEnv.DATABASE_URL && !realEnv.E2E_DATABASE_URL) {
  skip("database-backed cases", "DATABASE_URL is not exported");
} else {
  const conn = db.dbConnection();
  const admin = (sql) => db.psql(sql, { label: "selftest", unanchored: "selftest" });
  const TABLE = "e2e_guard_selftest";
  admin(`CREATE TABLE IF NOT EXISTS ${TABLE} (note text); TRUNCATE ${TABLE};`);
  try {
    const refused = attempt(() =>
      db.psql(`INSERT INTO ${TABLE} VALUES ('must not be written');`, {
        label: "t",
        anchorUserId: UUID,
      }),
    );
    record(
      "a user the database does not have: the call refuses",
      refused.message === `t: ${db.FOREIGN_DB_MESSAGE}`,
      refused.message,
    );
    record(
      "the refused call's SQL never ran (row count unchanged)",
      admin(`SELECT count(*) FROM ${TABLE};`)[0] === "0",
    );
    const hostName = (() => {
      try {
        return new URL(conn.url).hostname;
      } catch {
        return "";
      }
    })();
    record(
      "the real refusal carries no URL, user, password",
      leaks(refused.message, [
        conn.url,
        process.env.DB_USER,
        process.env.DB_PASSWORD,
        hostName === "localhost" ? "" : hostName,
      ]).length === 0,
      refused.message,
    );
    // SELFTEST-ONLY: the matching user is read from the database being checked. Never copy this: a real anchor comes
    // from the backend under test (currentUserId / the register response), otherwise the guard proves nothing.
    const existing = admin("SELECT id FROM users LIMIT 1;")[0];
    if (existing) {
      db.psql(`INSERT INTO ${TABLE} VALUES ('written');`, { label: "t", anchorUserId: existing });
      record(
        "a user the database has: the call runs and writes",
        admin(`SELECT count(*) FROM ${TABLE};`)[0] === "1",
      );
    } else {
      skip("matching-user case", "the users table is empty");
    }
  } finally {
    admin(`DROP TABLE IF EXISTS ${TABLE};`);
  }
}

setEnv(realEnv);
console.log(`\n${passed} passed, ${failed} failed, ${skipped} skipped`);
process.exit(failed === 0 ? 0 : 1);
