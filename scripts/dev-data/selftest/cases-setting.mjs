// Which DATABASE_URL is accepted, what a refusal says, and where the credentials come from.
import assert from "node:assert/strict";
import { chmodSync, existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { delimiter, join } from "node:path";
import { before, describe, it } from "node:test";
import { cli, expectations, freshDb, LANE_DB as DB, PASSWORD, ROLE, SETTING } from "./harness.mjs";
import { seeder } from "./seeds.mjs";

const BASE = "postgresql://localhost:5432/helio";

/** A second superuser whose password needs encoding in a URL: `+ & # % = ? @` and a space. */
const HARD_ROLE = `${ROLE}_hard`;
const HARD_PASSWORD = `${PASSWORD} p+&#%=?@x`;
/** As the driver reads a value: percent-decoded, with `+` as a space. */
const encoded = (value) => encodeURIComponent(value).replaceAll("%20", "+");

export function settingCases(context) {
  let cluster;
  let dashboard;
  let shimPath;
  let calls;
  let errors;
  let present;
  const target = () => `${DB}/${dashboard}`;

  describe("the database setting", () => {
    before(() => {
      cluster = context.cluster;
      freshDb(cluster, DB);
      const seed = seeder(cluster, DB);
      dashboard = seed.dashboard(seed.user());
      cluster.psql(
        "postgres",
        `CREATE ROLE ${HARD_ROLE} LOGIN SUPERUSER PASSWORD '${HARD_PASSWORD}';`,
      );
      const shim = join(cluster.tmp, "shim");
      calls = join(cluster.tmp, "psql-was-started");
      mkdirSync(shim);
      writeFileSync(join(shim, "psql"), `#!/bin/sh\necho started >> '${calls}'\nexit 2\n`);
      chmodSync(join(shim, "psql"), 0o755);
      shimPath = `${shim}${delimiter}${cluster.PATH}`;
      ({ errors, present } = expectations(cluster, target));
    });

    const host = /single literal loopback host/;
    const refused = (name) => new RegExp(`a parameter that is not accepted: ${name}\\n`);
    const repeated = (name) => new RegExp(`repeats the parameter ${name}\\n`);
    const noValue = (name) => new RegExp(`a parameter without a value: ${name}\\n`);
    const badValue = (name) => new RegExp(`an invalid value for the parameter ${name}\\n`);
    const encodedElsewhere = /percent-encoded outside the password/;
    const malformed = /malformed percent-encoding in its password/;
    // Every value that must not be echoed contains `sentinel`.
    const settings = [
      ["empty", "", /is empty/],
      ["not a URL", "sentinel nonsense", /not a postgresql URL/],
      ["another scheme", "jdbc:mysql://localhost:5432/helio", /not a postgresql URL/],
      ["a remote host", "jdbc:postgresql://db.sentinel.invalid:5432/helio", host],
      ["localhost.example.com", "postgresql://localhost.example.com:5432/helio", host],
      ["127.0.0.1.example.com", "postgresql://127.0.0.1.example.com/helio", host],
      ["127.1", "postgresql://127.1:5432/helio", host],
      ["0.0.0.0", "postgresql://0.0.0.0:5432/helio", host],
      ["several hosts", "postgresql://localhost:5432,db.sentinel.invalid:5432/helio", host],
      ["no host", "postgresql:///helio", host],
      ["a socket path as host", "postgresql:///var/run/postgresql/helio", host],
      ["a user part", "postgresql://sentinel:sentinel@localhost:5432/helio", /has a user part/],
      ["another port", "postgresql://localhost:5433/helio", /port other than 5432/],
      ["another database", "postgresql://localhost:5432/postgres", /not name a helio database/],
      ["a look-alike database", "postgresql://localhost:5432/helioprod", /not name a helio/],
      ["a trailing newline", `${BASE}\n`, /not name a helio database/],
      ["host=", `${BASE}?host=db.sentinel.invalid`, refused("host")],
      ["hostaddr=", `${BASE}?hostaddr=sentinel`, refused("hostaddr")],
      ["service=", `${BASE}?service=sentinel`, refused("service")],
      ["options=", `${BASE}?user=sentinel&options=-csentinel`, refused("options")],
      ["socketFactory=", `${BASE}?socketFactory=sentinel.Factory`, refused("socketFactory")],
      ["PGHOST=", `${BASE}?PGHOST=db.sentinel.invalid`, refused("PGHOST")],
      ["PGPORT=", `${BASE}?PGPORT=sentinel`, refused("PGPORT")],
      ["PGDBNAME=", `${BASE}?PGDBNAME=sentinel`, refused("PGDBNAME")],
      ["a socket path", `${BASE}?host=/var/run/sentinel`, refused("host")],
      ["an unlisted name", `${BASE}?sentinelname=sentinel`, refused("unknown")],
      ["a name in another case", `${BASE}?Password=sentinel`, refused("unknown")],
      ["an empty parameter", `${BASE}?`, refused("unknown")],
      ["a trailing &", `${BASE}?user=sentinel&`, refused("unknown")],
      ["a password holding a raw &", `${BASE}?password=a&sentinel`, noValue("unknown")],
      ["a name without =", `${BASE}?sslmode`, noValue("sslmode")],
      ["user twice", `${BASE}?user=sentinel&user=sentinel`, repeated("user")],
      ["password twice", `${BASE}?password=sentinel&password=sentinel`, repeated("password")],
      ["sslmode twice", `${BASE}?sslmode=disable&user=a&sslmode=sentinel`, repeated("sslmode")],
      ["an empty user", `${BASE}?user=`, badValue("user")],
      ["a user that is not a plain word", `${BASE}?user=sentinel/x`, badValue("user")],
      ["an empty sslmode", `${BASE}?sslmode=`, badValue("sslmode")],
      ["an encoded host", "postgresql://local%68ost:5432/helio", encodedElsewhere],
      ["an encoded user", `${BASE}?user=sentinel%61`, encodedElsewhere],
      ["an encoded sslmode", `${BASE}?sslmode=%64isable`, encodedElsewhere],
      ["an encoded name", `${BASE}?pass%77ord=sentinel`, encodedElsewhere],
      ["a broken escape in the password", `${BASE}?password=sentinel%zz`, malformed],
      ["a cut escape in the password", `${BASE}?password=sentinel%`, malformed],
      ["a raw # in the password", `${BASE}?password=sentinel#x`, /must be percent-encoded/],
    ];
    for (const [name, value, reason] of settings) {
      it(`a setting with ${name} is refused before psql starts`, async () => {
        rmSync(calls, { force: true });
        const env = { DATABASE_URL: value, PATH: shimPath };
        for (const message of await errors(2, reason, { env })) {
          assert.ok(!message.includes("sentinel"), "a value or an unlisted name was shown");
        }
        assert.equal(existsSync(calls), false, "psql was started");
      });
    }

    it("an unset setting, with no backend/.env, is refused before psql starts", async () => {
      rmSync(calls, { force: true });
      await errors(2, /DATABASE_URL is not set/, {
        env: { PATH: shimPath },
        unset: ["DATABASE_URL"],
      });
      assert.equal(existsSync(calls), false, "psql was started");
    });

    it("the psql shim does record a start (control)", async () => {
      rmSync(calls, { force: true });
      await errors(1, /psql could not connect/, { env: { PATH: shimPath } });
      assert.equal(existsSync(calls), true);
    });

    it("the accepted forms reach the server", async () => {
      for (const value of [
        "postgresql://127.0.0.1/helio",
        "jdbc:postgresql://localhost:5432/helio_hel12_scratch",
        `${BASE}?sslmode=require`,
        `${BASE}?sslmode=verify-full`,
      ]) {
        await present({ env: { DATABASE_URL: value } });
      }
      // Nothing listens on ::1 here: accepted by the parser, so it fails to connect instead of being refused.
      await errors(1, /psql could not connect/, {
        env: { DATABASE_URL: "postgresql://[::1]:5432/helio" },
      });
    });

    const url = (...pairs) => `jdbc:${BASE}?${pairs.join("&")}`;
    const credentials = () => [
      `user=${HARD_ROLE}`,
      `password=${encoded(HARD_PASSWORD)}`,
      "sslmode=require",
    ];
    const noDb = { unset: ["DB_USER", "DB_PASSWORD"] };

    for (const [order, pick] of [
      ["user, password, sslmode", [0, 1, 2]],
      ["sslmode, password, user", [2, 1, 0]],
    ]) {
      it(`${order} with an encoded password log in, for both verbs`, async () => {
        const seed = seeder(cluster, DB);
        const doomed = seed.dashboard(seed.user());
        const pairs = credentials();
        const options = { env: { DATABASE_URL: url(...pick.map((i) => pairs[i])) }, ...noDb };
        const rowId = `${DB}/${doomed}`;
        const before = await cli(cluster, "exists", "dashboard", rowId, options);
        assert.equal(before.stdout, "present\n", before.stderr);
        const gone = await cli(cluster, "delete", "dashboard", rowId, options);
        assert.equal(gone.code, 0, gone.stderr);
        assert.ok(!gone.stderr.includes(HARD_PASSWORD));
        const after = await cli(cluster, "exists", "dashboard", rowId, options);
        assert.equal(after.stdout, "absent\n", after.stderr);
      });
    }

    it("a URL user wins over DB_USER, and the password still comes from DB_PASSWORD", async () => {
      await present({ env: { DATABASE_URL: url(`user=${ROLE}`), DB_USER: "dd-nobody" } });
    });

    it("a URL password wins over DB_PASSWORD, and the user still comes from DB_USER", async () => {
      const good = url(`password=${encoded(PASSWORD)}`);
      await present({ env: { DATABASE_URL: good, DB_PASSWORD: "dd-sentinel-wrong" } });
      for (const bad of ["password=dd-sentinel-wrong", "password="]) {
        // The right DB_PASSWORD is there and must not be used.
        await errors(1, /psql could not connect/, { env: { DATABASE_URL: url(bad) } });
      }
    });

    it("an empty password= does not fall back to ~/.pgpass either", async () => {
      const pgpass = join(cluster.home, ".pgpass");
      writeFileSync(pgpass, `*:*:*:*:${PASSWORD}\n`);
      chmodSync(pgpass, 0o600);
      try {
        await errors(1, /psql could not connect/, { env: { DATABASE_URL: url("password=") } });
      } finally {
        rmSync(pgpass);
      }
    });

    it("a password that decodes to a NUL byte fails with fixed text", async () => {
      await errors(1, /^dev-data: failed\n$/, {
        env: { DATABASE_URL: url("password=sentinel%00") },
      });
    });

    it("backend/.env supplies the setting, and the process environment wins even when empty", async () => {
      const cwd = mkdtempSync(join(cluster.tmp, "envfile-"));
      mkdirSync(join(cwd, "backend"));
      writeFileSync(
        join(cwd, "backend/.env"),
        `# synthetic\nDATABASE_URL=${SETTING}\n  DB_USER = ${ROLE}\nDB_PASSWORD=${PASSWORD}\n`,
      );
      await present({ cwd, unset: ["DATABASE_URL", "DB_USER", "DB_PASSWORD"] });
      await errors(2, /is empty/, { cwd, env: { DATABASE_URL: "" } });
    });
  });
}
