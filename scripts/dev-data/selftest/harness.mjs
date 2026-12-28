// The selftest's throwaway Postgres cluster and the way it calls the CLI. It listens on its own free port and
// never on 5432, so nothing here can reach a developer's database.
import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { existsSync, mkdirSync, mkdtempSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";
import net from "node:net";
import os from "node:os";
import { delimiter, join, resolve } from "node:path";

export const REPO = resolve(import.meta.dirname, "../../..");
export const CLI = join(REPO, "scripts/dev-data.cjs");
export const TICKET = "HEL-999";
export const LANE_DB = "helio_hel999";

const require = createRequire(import.meta.url);
const SECRET = randomBytes(6).toString("hex");
export const ROLE = `dd_sentinel_role_${SECRET}`;
export const PASSWORD = `dd-sentinel-password-${SECRET}`;

/** initdb's directory: PATH first, else Debian/Ubuntu's /usr/lib/postgresql/<n>/bin. Never skips. */
function postgresBinDir() {
  for (const dir of (process.env.PATH ?? "").split(delimiter)) {
    if (dir && existsSync(join(dir, "initdb"))) return dir;
  }
  const base = "/usr/lib/postgresql";
  const versions = existsSync(base) ? readdirSync(base).map(Number).filter(Number.isInteger) : [];
  for (const n of versions.sort((a, b) => b - a)) {
    const dir = join(base, String(n), "bin");
    if (existsSync(join(dir, "initdb"))) return dir;
  }
  throw new Error("dev-data selftest: initdb not found; install PostgreSQL 16 or later");
}

function freePort() {
  return new Promise((done) => {
    const server = net.createServer();
    server.listen(0, "127.0.0.1", () => {
      const { port } = server.address();
      server.close(() => done(port));
    });
  });
}

function lanAddress() {
  const found = Object.values(os.networkInterfaces())
    .flat()
    .find((i) => i.family === "IPv4" && !i.internal);
  if (!found) throw new Error("dev-data selftest: no non-loopback IPv4 address to test with");
  return found.address;
}

export async function startCluster() {
  const bin = postgresBinDir();
  const tmp = mkdtempSync(join(os.tmpdir(), "dev-data-selftest-"));
  const data = join(tmp, "data");
  const lan = lanAddress();
  const port = await freePort();
  const PATH = `${bin}${delimiter}${process.env.PATH}`;
  const pwfile = join(tmp, "pw");
  writeFileSync(pwfile, PASSWORD);
  const adminEnv = {
    PATH,
    PGHOST: "127.0.0.1",
    PGPORT: String(port),
    PGUSER: "postgres",
    PGPASSWORD: PASSWORD,
  };
  const quiet = { env: { PATH }, stdio: ["ignore", "ignore", "pipe"] };
  execFileSync(
    join(bin, "initdb"),
    [
      "-D",
      data,
      "-U",
      "postgres",
      "-A",
      "scram-sha-256",
      `--pwfile=${pwfile}`,
      "-E",
      "UTF8",
      "--no-locale",
      "--no-sync",
    ],
    quiet,
  );
  writeFileSync(
    join(data, "pg_hba.conf"),
    `host all all 127.0.0.1/32 scram-sha-256\nhost all all ${lan}/32 scram-sha-256\n`,
  );
  writeFileSync(
    join(data, "postgresql.auto.conf"),
    `listen_addresses = '127.0.0.1,${lan}'\nport = ${port}\nunix_socket_directories = ''\nfsync = off\n`,
  );
  execFileSync(join(bin, "pg_ctl"), ["-D", data, "-l", join(tmp, "server.txt"), "-w", "start"], {
    env: { PATH },
    stdio: "ignore",
  });

  const psql = (db, sql, extra = []) =>
    execFileSync(
      join(bin, "psql"),
      ["-X", "-q", "-At", "-v", "ON_ERROR_STOP=1", "-d", db, ...extra],
      {
        env: adminEnv,
        input: sql,
        encoding: "utf8",
        stdio: ["pipe", "pipe", "pipe"],
      },
    ).trim();

  /** Sessions still held open; `stop` kills them, or a failed case would leave the run waiting on one. */
  const held = new Set();

  /** A second session that runs `sql` and stays in its transaction until the returned function commits it. */
  const holdOpen = async (db, sql) => {
    const child = spawn(join(bin, "psql"), ["-X", "-q", "-v", "ON_ERROR_STOP=1", "-d", db], {
      env: adminEnv,
      stdio: ["pipe", "ignore", "ignore"],
    });
    held.add(child);
    child.on("close", () => held.delete(child));
    child.stdin.write(`BEGIN;\n${sql}\n`);
    await waitFor(db, "state = 'idle in transaction'");
    return () =>
      new Promise((done) => {
        child.on("close", done);
        child.stdin.end("COMMIT;\n");
      });
  };

  /** Polls until some session on `db` matches. */
  const waitFor = async (db, condition) => {
    for (let i = 0; i < 100; i += 1) {
      const sql = `SELECT count(*) FROM pg_stat_activity WHERE datname = '${db}' AND ${condition};`;
      if (psql("postgres", sql) !== "0") return;
      await new Promise((done) => setTimeout(done, 50));
    }
    throw new Error(`dev-data selftest: no session reached: ${condition}`);
  };

  const stop = () => {
    for (const child of held) child.kill("SIGKILL");
    execFileSync(join(bin, "pg_ctl"), ["-D", data, "-m", "immediate", "-w", "stop"], {
      env: { PATH },
      stdio: "ignore",
    });
    rmSync(tmp, { recursive: true, force: true });
  };

  try {
    psql("postgres", "CREATE DATABASE tmpl;");
    const dir = join(REPO, "backend/src/main/resources/db/migration");
    const version = (f) => Number(/^V(\d+)__/.exec(f)[1]);
    for (const f of readdirSync(dir)
      .filter((n) => /^V\d+__.*\.sql$/.test(n))
      .sort((a, b) => version(a) - version(b))) {
      psql("tmpl", "", ["-1", "-f", join(dir, f)]);
    }
    psql("postgres", `CREATE ROLE ${ROLE} LOGIN SUPERUSER PASSWORD '${PASSWORD}';`);
  } catch (e) {
    stop();
    throw new Error(`dev-data selftest: cluster setup failed: ${e.stderr ?? e.message}`);
  }

  const home = join(tmp, "home");
  const cwd = join(tmp, "cwd");
  mkdirSync(home);
  mkdirSync(cwd);
  return { bin, tmp, port, lan, PATH, home, cwd, psql, holdOpen, waitFor, stop };
}

/** Drops and re-creates a database from the migrated template. */
export function freshDb(cluster, name) {
  cluster.psql(
    "postgres",
    `DROP DATABASE IF EXISTS ${name} WITH (FORCE);\nCREATE DATABASE ${name} TEMPLATE tmpl;`,
  );
}

export const SETTING = "jdbc:postgresql://localhost:5432/helio";

export function baseEnv(cluster, extra = {}) {
  return {
    PATH: cluster.PATH,
    HOME: cluster.home,
    DATABASE_URL: SETTING,
    DB_USER: ROLE,
    DB_PASSWORD: PASSWORD,
    CONCERTINO_TICKET_ID: TICKET,
    ...extra,
  };
}

/** Every call's output is checked for the setting, the role and the password before it is returned. */
function assertClean(result, env) {
  const text = result.stdout + result.stderr;
  for (const value of [env.DATABASE_URL, env.DB_USER, env.DB_PASSWORD, ROLE, PASSWORD, "jdbc:"]) {
    if (value && value.length > 3 && text.includes(value)) {
      throw new Error("output contains a connection value");
    }
  }
}

/** The real entry, in process, so that the port can be passed. A missing implementation is code 127. */
export async function cli(cluster, verb, kind, id, { env = {}, cwd, port, unset = [] } = {}) {
  const full = baseEnv(cluster, {
    CONCERTINO_FIXTURE_KIND: kind,
    CONCERTINO_FIXTURE_ID: id,
    ...env,
  });
  for (const key of unset) delete full[key];
  let result;
  if (!existsSync(CLI)) {
    result = { code: 127, stdout: "", stderr: "no implementation" };
  } else {
    result = await require(CLI).main({
      argv: [verb],
      env: full,
      cwd: cwd ?? cluster.cwd,
      port: port ?? cluster.port,
    });
  }
  assertClean(result, full);
  return result;
}

/** The two outcomes most cases assert, for the dashboard that `target()` names. */
export function expectations(cluster, target) {
  return {
    /** Refused or failed: that status, nothing on stdout, the reason on stderr. Returns the messages. */
    async errors(
      code,
      reason,
      { verbs = ["exists", "delete"], kind = "dashboard", rowId, ...options } = {},
    ) {
      const messages = [];
      for (const verb of verbs) {
        const result = await cli(cluster, verb, kind, rowId ?? target(), options);
        assert.equal(result.code, code, `${verb}: ${result.stderr}`);
        assert.equal(result.stdout, "", verb);
        assert.match(result.stderr, reason, verb);
        messages.push(result.stderr);
      }
      return messages;
    },
    async present(options = {}) {
      const result = await cli(cluster, "exists", "dashboard", target(), options);
      assert.equal(result.stdout, "present\n", result.stderr);
      assert.equal(result.code, 0);
    },
  };
}

/** The script as a process. Only for calls that never connect (refused first, or no psql): it has no port flag. */
export function cliProcess(args, env, cwd) {
  return new Promise((done) => {
    const child = spawn(process.execPath, [CLI, ...args], {
      env,
      cwd,
      stdio: ["ignore", "pipe", "pipe"],
    });
    let stdout = "";
    let stderr = "";
    child.stdout.on("data", (d) => (stdout += d));
    child.stderr.on("data", (d) => (stderr += d));
    child.on("close", (code) => done({ code, stdout, stderr }));
  });
}

/** A loopback port that forwards to the server's non-loopback address, as a tunnel would. */
export function forwarder(cluster) {
  const sockets = new Set();
  const server = net.createServer((local) => {
    const remote = net.connect(cluster.port, cluster.lan);
    for (const s of [local, remote]) {
      sockets.add(s);
      s.on("error", () => s.destroy());
      s.on("close", () => sockets.delete(s));
    }
    local.pipe(remote);
    remote.pipe(local);
  });
  return new Promise((done) => {
    server.listen(0, "127.0.0.1", () =>
      done({
        port: server.address().port,
        close: () => {
          for (const s of sockets) s.destroy();
          server.close();
        },
      }),
    );
  });
}
