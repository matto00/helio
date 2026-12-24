// A row recorded under the wrong kind or the wrong database must not read `absent`: teardown would pass and
// the row would stay.
import assert from "node:assert/strict";
import { beforeEach, describe, it } from "node:test";
import { cli, freshDb, LANE_DB as LANE } from "./harness.mjs";
import { fingerprint, id, seeder } from "./seeds.mjs";

const KINDS = ["user", "dashboard", "pipeline", "data-source"];
const DATABASES = ["helio", LANE];

/** A row of `kind` in `db`, returned as its id. */
function seedRow(cluster, db, kind) {
  const seed = seeder(cluster, db);
  const owner = seed.user();
  if (kind === "user") return owner;
  if (kind === "dashboard") return seed.dashboard(owner);
  if (kind === "data-source") return seed.source(owner);
  return seed.pipeline(owner, [seed.source(owner)]).id;
}

export function lookupCases(context) {
  let cluster;

  const exists = (kind, database, rowId) => cli(cluster, "exists", kind, `${database}/${rowId}`);

  async function foundAs(result, kind, database) {
    assert.equal(result.code, 1, result.stderr);
    assert.equal(result.stdout, "");
    assert.match(result.stderr, new RegExp(`found as: ${kind} in ${database};`));
  }

  async function absent(result) {
    assert.deepEqual([result.code, result.stdout], [0, "absent\n"], result.stderr);
  }

  /** Runs `check` with `db` out of the way. */
  async function without(db, check) {
    cluster.psql("postgres", `ALTER DATABASE ${db} RENAME TO parked;`);
    try {
      await check();
    } finally {
      cluster.psql("postgres", `ALTER DATABASE parked RENAME TO ${db};`);
    }
  }

  describe("an item recorded under the wrong kind or database", () => {
    beforeEach(() => {
      cluster = context.cluster;
      for (const db of DATABASES) freshDb(cluster, db);
    });

    for (const kind of KINDS) {
      it(`a ${kind} recorded as another kind is found, in either database`, async () => {
        const wrong = KINDS[(KINDS.indexOf(kind) + 1) % KINDS.length];
        for (const database of DATABASES) {
          const rowId = seedRow(cluster, database, kind);
          await foundAs(await exists(wrong, database, rowId), kind, database);
        }
      });

      it(`a ${kind} in helio recorded under the lane database is found, lane there or gone`, async () => {
        const rowId = seedRow(cluster, "helio", kind);
        const before = fingerprint(cluster, "helio");
        await foundAs(await exists(kind, LANE, rowId), kind, "helio");
        await without(LANE, async () => foundAs(await exists(kind, LANE, rowId), kind, "helio"));
        assert.equal(fingerprint(cluster, "helio"), before);
      });

      it(`a ${kind} in the lane database recorded under helio is found`, async () => {
        const rowId = seedRow(cluster, LANE, kind);
        await foundAs(await exists(kind, "helio", rowId), kind, LANE);
      });
    }

    it("an id that is nowhere is absent, also when the other database is missing", async () => {
      for (const database of DATABASES) await absent(await exists("dashboard", database, id()));
      await without(LANE, async () => absent(await exists("dashboard", "helio", id())));
      await without("helio", async () => absent(await exists("dashboard", LANE, id())));
    });

    it("another database that cannot be read is an error, not absent", async () => {
      await without(LANE, async () => {
        cluster.psql("postgres", `CREATE DATABASE ${LANE};`);
        try {
          const result = await exists("dashboard", "helio", id());
          assert.deepEqual([result.code, result.stdout], [1, ""]);
          assert.match(result.stderr, /the query failed/);
        } finally {
          cluster.psql("postgres", `DROP DATABASE ${LANE};`);
        }
      });
    });
  });
}
