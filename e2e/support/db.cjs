// HEL-1301 / HEL-2049 — the one e2e DB connection, run through `psql`. Extracted from historySeed.ts so the
// throwaway-user cleanup shares it.
//
// The connection comes from the Playwright process environment ONLY: `E2E_DATABASE_URL`, else `DATABASE_URL`, plus
// `DB_USER` / `DB_PASSWORD`. No database value is ever read from `backend/.env` (that file names the shared dev
// database, so a fallback silently seeds a database the backend under test does not use — HEL-2030). With no URL set a
// call throws before `psql` is spawned.
//
// Every test-scoped call is anchored to a user the backend under test registered: in the same psql session, before
// the caller's SQL, a guard raises unless that user exists in the connected database, so a URL that is set but names a
// different database refuses before anything is written. A call that is not test-scoped says so with `unanchored`.
//
// Nothing about the connection is ever printed. A failure carries only fixed text or psql's own stderr, bounded and
// scrubbed of the resolved URL, user and password (psql's execFileSync error message embeds the whole argv, i.e. the
// connection URL, which is why the raw error is never interpolated).

// CommonJS on purpose: Playwright transpiles imports of TS/ESM-syntax files into CJS, which a `.mjs`
// file with `import` statements cannot survive; a `.cjs` module loads identically from the specs'
// TS and from plain `node` (the selftests).
const { execFileSync } = require("node:child_process");
const { existsSync, readFileSync } = require("node:fs");
const { resolve } = require("node:path");

const ENV_FILE = resolve(__dirname, "../../backend/.env");
const MAX_STDERR_CHARS = 600;
/** The only keys read from `backend/.env`: the uploads root (not a database value). */
const UPLOADS_KEYS = ["HELIO_UPLOADS_ROOT", "HELIO_UPLOADS_DIR"];
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const NO_URL_MESSAGE =
  "e2e db: no database URL: export DATABASE_URL (the value the backend under test was started with) " +
  "and DB_USER, or E2E_DATABASE_URL";
const FOREIGN_DB_MESSAGE =
  "e2e db: the backend under test's user is not in this database; the helpers are connected to a different " +
  "database from the backend (check DATABASE_URL / E2E_DATABASE_URL)";

function readEnvKeys(path, keys) {
  if (!existsSync(path)) return {};
  const out = {};
  for (const line of readFileSync(path, "utf8").split("\n")) {
    const m = /^\s*([A-Z_][A-Z0-9_]*)\s*=\s*(.*?)\s*$/.exec(line);
    if (m && keys.includes(m[1])) out[m[1]] = m[2].replace(/^(['"])(.*)\1$/, "$2");
  }
  return out;
}

/** `baseEnv` plus `PGUSER`/`PGPASSWORD` for the given non-empty credentials (libpq reads them; a URL's own
 *  embedded user/password still wins there). Pure: shared by `dbConnection` and the prune script. */
function credentialEnv(baseEnv, user, password) {
  return {
    ...baseEnv,
    ...(user ? { PGUSER: user } : {}),
    ...(password ? { PGPASSWORD: password } : {}),
  };
}

/** The user, password and host embedded in a connection URL, so an error that names them separately is scrubbed too. */
function urlParts(url) {
  try {
    const u = new URL(url);
    return [decodeURIComponent(u.username), decodeURIComponent(u.password), u.hostname];
  } catch {
    return [];
  }
}

/** Resolves the connection from the process environment only (`env` is injectable for the selftest). */
function dbConnection(env = process.env) {
  const jdbc = env.E2E_DATABASE_URL || env.DATABASE_URL;
  if (!jdbc) throw new Error(NO_URL_MESSAGE);
  const url = jdbc.replace(/^jdbc:/, "");
  const user = env.DB_USER;
  const password = env.DB_PASSWORD;
  return {
    url,
    secrets: [jdbc, url, user, password, ...urlParts(url)],
    env: credentialEnv(env, user, password),
  };
}

/** Removes every non-empty secret from `text`; longest first so a URL goes before its parts. */
function scrubSecrets(text, secrets) {
  return [...new Set(secrets.filter((s) => typeof s === "string" && s.length > 0))]
    .sort((a, b) => b.length - a.length)
    .reduce((acc, s) => acc.split(s).join("<redacted>"), String(text));
}

/** SQL prepended to a test-scoped call: prints nothing, raises the fixed message unless the user exists. */
function anchorGuardSql(anchorUserId) {
  return (
    "DO $e2eguard$ BEGIN IF NOT EXISTS (SELECT 1 FROM users WHERE id = '" +
    anchorUserId +
    "'::uuid) THEN RAISE EXCEPTION '" +
    FOREIGN_DB_MESSAGE.replace(/'/g, "''") +
    "'; END IF; END $e2eguard$;\n"
  );
}

/**
 * Runs `sql` through psql and returns the non-empty output lines.
 *
 * `options`: `label` (prefix of every thrown message); exactly one of
 *   - `anchorUserId`: the id of a user the BACKEND UNDER TEST registered (never one read from this database), checked
 *     in the same session before `sql` runs; or
 *   - `unanchored`: a non-empty reason string for a call that is not test-scoped (run teardown, maintenance, selftests);
 * and optionally `connection` (injectable for the selftests; the default resolves it from the environment) and
 * `exec` (the `execFileSync` seam the selftest uses to prove nothing is spawned).
 *
 * @param {string} sql
 * @param {{ label?: string, anchorUserId?: string, unanchored?: string,
 *   connection?: { url: string, env: Record<string, string | undefined>, secrets: unknown[] },
 *   exec?: (cmd: string, args: string[], opts: object) => string }} options
 * @returns {string[]}
 */
function psql(sql, options) {
  const {
    label = "e2e db",
    anchorUserId,
    unanchored,
    connection,
    exec = execFileSync,
  } = options ?? {};
  const hasAnchor = anchorUserId !== undefined;
  if (hasAnchor === (typeof unanchored === "string" && unanchored !== "")) {
    throw new Error(`${label}: psql needs exactly one of anchorUserId or unanchored: "<reason>"`);
  }
  if (hasAnchor && !(typeof anchorUserId === "string" && UUID_RE.test(anchorUserId))) {
    throw new Error(`${label}: anchorUserId must be the backend-registered user's UUID`);
  }
  const { url, env, secrets } = connection ?? dbConnection();
  const input = hasAnchor ? anchorGuardSql(anchorUserId) + sql : sql;
  try {
    const out = exec("psql", ["-q", "-At", "-v", "ON_ERROR_STOP=1", url], {
      input,
      env,
      encoding: "utf8",
      stdio: ["pipe", "pipe", "pipe"],
    });
    return out.split("\n").filter((l) => l !== "");
  } catch (e) {
    const rawStderr = typeof e?.stderr === "string" ? e.stderr : "";
    // Detected on the RAW stderr: a user/host that is a substring of the fixed message must not turn the
    // refusal into the generic error once scrubbed. The fixed message itself carries no connection detail.
    if (hasAnchor && rawStderr.includes(FOREIGN_DB_MESSAGE))
      throw new Error(`${label}: ${FOREIGN_DB_MESSAGE}`);
    const stderr = scrubSecrets(rawStderr, secrets).trim();
    const reason =
      e?.code === "ENOENT"
        ? "psql is not installed"
        : stderr.slice(0, MAX_STDERR_CHARS) ||
          `exit status ${e?.status ?? "unknown"}${e?.code ? ` (${e.code})` : ""}`;
    throw new Error(`${label}: psql failed (is psql installed and the DB reachable?): ${reason}`);
  }
}

/** The uploads-root keys of the worktree's `backend/.env` (empty when absent). Only `HELIO_UPLOADS_ROOT` and
 *  `HELIO_UPLOADS_DIR` are ever read from it, never a database value. The path is injectable for the selftest. */
function readUploadsEnv(path = ENV_FILE) {
  return readEnvKeys(path, UPLOADS_KEYS);
}

module.exports = {
  FOREIGN_DB_MESSAGE,
  NO_URL_MESSAGE,
  credentialEnv,
  dbConnection,
  scrubSecrets,
  psql,
  readUploadsEnv,
};
