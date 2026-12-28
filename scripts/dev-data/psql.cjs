// Runs one script through psql against the pinned server. The connection goes through the environment only,
// and psql's own messages are never passed on, because they name the host and the role.
const { spawn } = require("node:child_process");
const { DevDataError } = require("./target.cjs");

const TIMEOUT_MS = 90_000;
/** Lines that this script's own SQL raised. */
const OWN_ERROR = /^(?:psql:[^\n]*?: )?ERROR:\s+(dev-data: [^\n]*)$/m;

function childEnv(env, server, port, database, values) {
  const out = {};
  for (const [key, value] of Object.entries(env)) {
    if (!key.startsWith("PG") && !["DATABASE_URL", "DB_USER", "DB_PASSWORD"].includes(key)) {
      out[key] = value;
    }
  }
  return {
    ...out,
    LC_ALL: "C",
    PGHOST: server.host,
    PGHOSTADDR: server.host,
    PGPORT: String(port),
    PGSSLMODE: "disable",
    PGCONNECT_TIMEOUT: "10",
    PGDATABASE: database,
    ...(server.user ? { PGUSER: server.user } : {}),
    ...(server.password !== undefined ? { PGPASSWORD: server.password } : {}),
    // An empty `password=` is the password: libpq would otherwise look for one in ~/.pgpass.
    ...(server.password === "" ? { PGPASSFILE: "/dev/null" } : {}),
    ...values,
  };
}

function ownError(message) {
  const error = new DevDataError(message.startsWith("dev-data: refusing") ? 2 : 1, "");
  error.message = message;
  return error;
}

/** Resolves to psql's stdout, or rejects with a DevDataError of fixed text. */
function runPsql({ env, server, port, database, values }, script) {
  return new Promise((resolve, reject) => {
    const child = spawn(
      "psql",
      ["-X", "-w", "-q", "-A", "-t", "-v", "ON_ERROR_STOP=1", "-v", "VERBOSITY=terse"],
      {
        env: childEnv(env, server, port, database, values),
        stdio: ["pipe", "pipe", "pipe"],
      },
    );
    // Our own timer, not spawn's `timeout`: Node clears that one on `exit` only, and a program that can't be started
    // never exits, so the process stayed alive for the whole limit.
    const timer = setTimeout(() => child.kill("SIGKILL"), TIMEOUT_MS);
    let stdout = "";
    let stderr = "";
    child.stdout.on("data", (d) => (stdout += d));
    child.stderr.on("data", (d) => (stderr += d));
    child.stdin.on("error", () => {});
    child.on("error", () => {
      clearTimeout(timer);
      reject(new DevDataError(1, "psql could not be started"));
    });
    child.on("close", (status) => {
      clearTimeout(timer);
      if (status === 0) return resolve(stdout);
      const own = OWN_ERROR.exec(stderr)?.[1];
      if (own) return reject(ownError(own));
      return reject(
        new DevDataError(1, status === 2 ? "psql could not connect" : "the query failed"),
      );
    });
    child.stdin.end(script);
  });
}

module.exports = { runPsql };
