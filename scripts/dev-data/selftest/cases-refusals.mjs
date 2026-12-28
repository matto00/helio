// Every way the commands refuse or fail, and that none of them answers `absent`.
import assert from "node:assert/strict";
import { chmodSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import net from "node:net";
import { delimiter, join } from "node:path";
import { before, describe, it } from "node:test";
import {
  baseEnv,
  cli,
  cliProcess,
  expectations,
  forwarder,
  freshDb,
  LANE_DB as DB,
  PASSWORD,
  ROLE,
} from "./harness.mjs";
import { fingerprint, id, seeder } from "./seeds.mjs";

export function refusalCases(context) {
  let cluster;
  let dashboard;
  let errors;
  let present;
  const target = () => `${DB}/${dashboard}`;

  describe("refusals and errors", () => {
    before(() => {
      cluster = context.cluster;
      freshDb(cluster, DB);
      freshDb(cluster, "helio");
      const seed = seeder(cluster, DB);
      dashboard = seed.dashboard(seed.user());
      ({ errors, present } = expectations(cluster, target));
    });

    it("the script as a process refuses with status 2 and an empty stdout", async () => {
      const env = baseEnv(cluster, {
        CONCERTINO_FIXTURE_KIND: "dashboard",
        CONCERTINO_FIXTURE_ID: target(),
      });
      delete env.DATABASE_URL;
      const result = await cliProcess(["exists"], env, cluster.cwd);
      assert.deepEqual([result.code, result.stdout], [2, ""]);
      assert.match(result.stderr, /DATABASE_URL is not set/);
      const usage = await cliProcess(["probe"], env, cluster.cwd);
      assert.deepEqual([usage.code, usage.stdout], [2, ""]);
      assert.match(usage.stderr, /usage/);
    });

    describe("a server that does not prove it is a local dev server", () => {
      const unchanged = async (check) => {
        const before = fingerprint(cluster, DB);
        await check();
        assert.equal(fingerprint(cluster, DB), before);
      };

      it("a session that is not a superuser", async () => {
        const plain = `${ROLE}_plain`;
        cluster.psql("postgres", `CREATE ROLE ${plain} LOGIN PASSWORD '${PASSWORD}';`);
        await unchanged(() => errors(2, /not a superuser/, { env: { DB_USER: plain } }));
      });

      it("a cloudsqladmin database", async () => {
        cluster.psql("postgres", "CREATE DATABASE cloudsqladmin;");
        try {
          await unchanged(() => errors(2, /Cloud SQL/));
        } finally {
          cluster.psql("postgres", "DROP DATABASE cloudsqladmin;");
        }
      });

      it("a cloudsqlsuperuser role", async () => {
        cluster.psql("postgres", "CREATE ROLE cloudsqlsuperuser;");
        try {
          await unchanged(() => errors(2, /Cloud SQL/));
        } finally {
          cluster.psql("postgres", "DROP ROLE cloudsqlsuperuser;");
        }
      });

      it("a loopback port forwarded to another address", async () => {
        const tunnel = await forwarder(cluster);
        try {
          await unchanged(() => errors(2, /server address is not loopback/, { port: tunnel.port }));
        } finally {
          tunnel.close();
        }
      });
    });

    describe("exists", () => {
      const lane = () => ({ rowId: `${DB}/${id()}` });

      it("says absent for a row that is not there", async () => {
        const result = await cli(cluster, "exists", "dashboard", lane().rowId);
        assert.deepEqual([result.code, result.stdout], [0, "absent\n"]);
      });

      it("says absent when this ticket's lane database is gone, and delete then fails", async () => {
        cluster.psql("postgres", `ALTER DATABASE ${DB} RENAME TO parked;`);
        try {
          const result = await cli(cluster, "exists", "dashboard", target());
          assert.deepEqual([result.code, result.stdout], [0, "absent\n"]);
          await errors(1, /psql could not connect|does not exist/, { verbs: ["delete"] });
        } finally {
          cluster.psql("postgres", `ALTER DATABASE parked RENAME TO ${DB};`);
        }
      });

      it("fails when the helio database is missing", async () => {
        cluster.psql("postgres", "ALTER DATABASE helio RENAME TO parked;");
        try {
          await errors(1, /there is no helio database/, {
            verbs: ["exists"],
            rowId: `helio/${id()}`,
          });
        } finally {
          cluster.psql("postgres", "ALTER DATABASE parked RENAME TO helio;");
        }
      });

      it("fails when psql answers something other than a count of one row", async () => {
        const shim = join(cluster.tmp, "odd-psql");
        mkdirSync(shim);
        writeFileSync(join(shim, "psql"), "#!/bin/sh\necho 2\n");
        chmodSync(join(shim, "psql"), 0o755);
        await errors(1, /the query gave no count/, {
          verbs: ["exists"],
          env: { PATH: `${shim}${delimiter}${cluster.PATH}` },
        });
      });

      it("fails when the table is missing", async () => {
        cluster.psql("postgres", `ALTER DATABASE ${DB} RENAME TO parked;\nCREATE DATABASE ${DB};`);
        try {
          await errors(1, /the query failed/, { verbs: ["exists"] });
        } finally {
          cluster.psql("postgres", `DROP DATABASE ${DB};\nALTER DATABASE parked RENAME TO ${DB};`);
        }
      });

      it("fails when the server is unreachable or rejects the login", async () => {
        const dead = await new Promise((done) => {
          const server = net.createServer().listen(0, "127.0.0.1", () => {
            const { port } = server.address();
            server.close(() => done(port));
          });
        });
        await errors(1, /psql could not connect/, { port: dead });
        await errors(1, /psql could not connect/, { env: { DB_PASSWORD: "dd-sentinel-wrong" } });
        await errors(1, /psql could not be started/, { env: { PATH: cluster.home } });
        // The command as a process must also end then, not sit out the query time limit (90 s).
        const env = baseEnv(cluster, {
          CONCERTINO_FIXTURE_KIND: "dashboard",
          CONCERTINO_FIXTURE_ID: target(),
          PATH: cluster.home,
        });
        const started = Date.now();
        const result = await cliProcess(["exists"], env, cluster.cwd);
        const took = Date.now() - started;
        assert.equal(result.code, 1, result.stderr);
        assert.match(result.stderr, /psql could not be started/);
        assert.ok(took < 10_000, `the process took ${took} ms to end`);
      });
    });

    it("a bad kind, id or database is refused and never answers absent", async () => {
      const uuid = id();
      const bad = [
        ["panel", `${DB}/${uuid}`, /unknown kind.*throwaway user/],
        ["users", `${DB}/${uuid}`, /unknown kind/],
        ["toString", `${DB}/${uuid}`, /unknown kind/],
        ["", `${DB}/${uuid}`, /unknown kind/],
        ["dashboard", uuid, /<database>\/<uuid>/],
        ["dashboard", "", /<database>\/<uuid>/],
        ["dashboard", `${DB}/${uuid.toUpperCase()}`, /<database>\/<uuid>/],
        ["dashboard", `${DB}/${uuid}/x`, /<database>\/<uuid>/],
        ["dashboard", `${DB}/x' OR '1'='1`, /<database>\/<uuid>/],
        ["dashboard", `${DB}/${uuid}'; DROP TABLE users; --`, /<database>\/<uuid>/],
        ["dashboard", `helio_hel998/${uuid}`, /not allowed for this ticket/],
        ["dashboard", `${DB}_x/${uuid}`, /not allowed for this ticket/],
        ["dashboard", `postgres/${uuid}`, /not allowed for this ticket/],
        [
          "dashboard",
          `helio"; DROP DATABASE helio; --/${uuid}`,
          /not allowed for this ticket|<database>\/<uuid>/,
        ],
      ];
      for (const [kind, rowId, reason] of bad) await errors(2, reason, { kind, rowId });
      await errors(2, /not allowed for this ticket/, { unset: ["CONCERTINO_TICKET_ID"] });
    });

    it("inherited PG variables and ~/.psqlrc have no effect", async () => {
      writeFileSync(join(cluster.home, ".psqlrc"), "\\echo psqlrc-ran\n\\set ON_ERROR_STOP off\n");
      writeFileSync(join(cluster.home, "pg_service.conf"), "[x]\nhost=203.0.113.9\n");
      const env = {
        PGHOST: "203.0.113.9",
        PGHOSTADDR: "203.0.113.9",
        PGPORT: "1",
        PGDATABASE: "postgres",
        PGUSER: "nobody",
        PGPASSWORD: "dd-sentinel-wrong",
        PGSERVICE: "x",
        PGSERVICEFILE: join(cluster.home, "pg_service.conf"),
        PGOPTIONS: "-c default_transaction_read_only=on",
        PGSSLMODE: "require",
      };
      try {
        await present({ env });
        const result = await cli(cluster, "delete", "dashboard", target(), { env });
        assert.equal(result.code, 0, result.stderr);
        assert.equal(result.stdout, "");
      } finally {
        rmSync(join(cluster.home, ".psqlrc"));
      }
    });
  });
}
