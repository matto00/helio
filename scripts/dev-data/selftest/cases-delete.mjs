// What delete removes, what it keeps and what it refuses.
import assert from "node:assert/strict";
import { beforeEach, describe, it } from "node:test";
import { cli, freshDb, LANE_DB as DB } from "./harness.mjs";
import { fullDashboard, fullPipeline, fullSource } from "./graphs.mjs";
import { count, fingerprint, id, ownerColumns, seeder } from "./seeds.mjs";

export function deleteCases(context) {
  let cluster;
  let seed;
  const fresh = () => {
    cluster = context.cluster;
    freshDb(cluster, DB);
    seed = seeder(cluster, DB);
  };
  const run = (verb, kind, rowId, options) => cli(cluster, verb, kind, `${DB}/${rowId}`, options);
  const TABLES = {
    user: "users",
    dashboard: "dashboards",
    pipeline: "pipelines",
    "data-source": "data_sources",
  };

  async function answer(kind, rowId) {
    const result = await run("exists", kind, rowId);
    assert.equal(result.code, 0, result.stderr);
    return result.stdout;
  }

  async function deleted(kind, rowId) {
    assert.equal(await answer(kind, rowId), "present\n");
    const result = await run("delete", kind, rowId);
    assert.equal(result.code, 0, result.stderr);
    assert.equal(result.stdout, "");
    assert.equal(await answer(kind, rowId), "absent\n");
  }

  async function refused(kind, rowId, reason) {
    const before = fingerprint(cluster, DB);
    const result = await run("delete", kind, rowId);
    assert.equal(result.code, 2, result.stderr);
    assert.equal(result.stdout, "");
    assert.match(result.stderr, reason);
    assert.equal(fingerprint(cluster, DB), before, "a refusal changed the database");
  }

  /** As fixtures-ledger.cjs tears down: newest first, repeating while anything still comes away. */
  async function teardown(recorded) {
    let pending = [...recorded].reverse();
    let progress = true;
    while (progress && pending.length) {
      progress = false;
      const left = [];
      for (const [kind, rowId] of pending) {
        if ((await answer(kind, rowId)) === "present\n") await run("delete", kind, rowId);
        if ((await answer(kind, rowId)) === "absent\n") progress = true;
        else left.push([kind, rowId]);
      }
      pending = left;
    }
    return pending;
  }

  describe("delete removes exactly one recorded item", () => {
    beforeEach(fresh);

    const builders = {
      user: () => {
        const user = seed.user();
        seed.everything(user);
        return user;
      },
      dashboard: (owner) => fullDashboard(seed, owner),
      pipeline: (owner) => fullPipeline(seed, owner).pipeline.id,
      "data-source": (owner) => fullSource(seed, owner),
    };
    for (const [kind, build] of Object.entries(builders)) {
      it(`${kind}: the row and what only it owns go, an identical neighbour stays`, async () => {
        const owner = seed.user("person@dev.invalid");
        const empty = fingerprint(cluster, DB);
        const doomed = build(owner);
        const neighbour = build(owner);
        const both = fingerprint(cluster, DB);
        await deleted(kind, doomed);
        assert.equal(count(cluster, DB, TABLES[kind], "id", neighbour), 1);
        const after = fingerprint(cluster, DB);
        assert.notEqual(after, both);
        assert.notEqual(after, empty);
        assert.equal(await answer(kind, neighbour), "present\n");
        // The neighbour's own rows are intact: deleting it too leaves only what the two shared.
        await deleted(kind, neighbour);
        const counts = (text) => new Map(text.split("\n").map((l) => l.split("|").slice(0, 2)));
        const left = counts(fingerprint(cluster, DB));
        const half = counts(after);
        const full = counts(both);
        for (const [table, n] of full) {
          const shared = [
            "stored_object_deletions",
            "data_sources",
            "resource_folders",
            "dashboard_folders",
          ];
          if (shared.includes(table) && kind !== "user") continue;
          assert.equal(
            Number(n) - Number(half.get(table)),
            Number(half.get(table)) - Number(left.get(table)),
            table,
          );
        }
      });
    }

    it("user: a row in every owned table, a two-root pipeline and a credentialed connector all go", async () => {
      const user = seed.user();
      const other = seed.user();
      seed.everything(user);
      seed.everything(other);
      const columns = ownerColumns(cluster, DB);
      assert.ok(columns.length >= 38, `only ${columns.length} owner columns found`);
      for (const [table, column] of columns)
        assert.ok(count(cluster, DB, table, column, user) > 0, `no seed: ${table}`);
      const kept = columns.map(([table, column]) => count(cluster, DB, table, column, other));
      await deleted("user", user);
      for (const [table, column] of columns)
        assert.equal(count(cluster, DB, table, column, user), 0, table);
      assert.deepEqual(
        columns.map(([table, column]) => count(cluster, DB, table, column, other)),
        kept,
      );
      assert.equal(count(cluster, DB, "users", "id", other), 1);
    });

    /** Two owned tables added after the script was written; `aa_first` cannot go before `zz_second`. */
    const addOrderedTables = () =>
      cluster.psql(
        DB,
        `CREATE TABLE aa_first (id uuid PRIMARY KEY, owner_id uuid NOT NULL REFERENCES users(id));
         CREATE TABLE zz_second (id uuid PRIMARY KEY, owner_id uuid NOT NULL REFERENCES users(id),
                                 first_id uuid NOT NULL REFERENCES aa_first(id));`,
      );

    it("user: a new table that constrains the order needs a second pass, and no list edit", async () => {
      addOrderedTables();
      const user = seed.user();
      const first = seed.add("aa_first", { id: id(), owner_id: user });
      seed.add("zz_second", { id: id(), owner_id: user, first_id: first });
      await deleted("user", user);
      assert.equal(count(cluster, DB, "aa_first", "owner_id", user), 0);
    });

    it("user: rows that no order can delete fail loudly and change nothing", async () => {
      addOrderedTables();
      cluster.psql(DB, "ALTER TABLE aa_first ADD second_id uuid REFERENCES zz_second(id);");
      const user = seed.user();
      const first = seed.add("aa_first", { id: id(), owner_id: user });
      const second = seed.add("zz_second", { id: id(), owner_id: user, first_id: first });
      cluster.psql(DB, `UPDATE aa_first SET second_id = '${second}';`);
      const before = fingerprint(cluster, DB);
      const result = await run("delete", "user", user);
      assert.equal(result.code, 1, result.stderr);
      assert.match(result.stderr, /could not be deleted in any order/);
      assert.equal(fingerprint(cluster, DB), before);
    });

    it("a delete the database swallows is a failure, not a success", async () => {
      const dashboard = seed.dashboard(seed.user());
      cluster.psql(
        DB,
        `CREATE FUNCTION swallow() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NULL; END';
         CREATE TRIGGER swallow BEFORE DELETE ON dashboards FOR EACH ROW EXECUTE FUNCTION swallow();`,
      );
      const result = await run("delete", "dashboard", dashboard);
      assert.equal(result.code, 1, result.stderr);
      assert.match(result.stderr, /the row was not deleted/);
    });

    it("a missing row is a failure, not a success", async () => {
      const result = await run("delete", "dashboard", id());
      assert.equal(result.code, 1);
      assert.match(result.stderr, /no dashboards row/);
    });
  });

  describe("a delete that would reach someone else's rows changes nothing", () => {
    let a;
    let b;
    beforeEach(() => {
      fresh();
      a = seed.user();
      b = seed.user();
    });

    it("another user's panel on this user's dashboard (user and dashboard kinds)", async () => {
      const dashboard = seed.dashboard(a);
      seed.panel(dashboard, b);
      await refused("user", a, /another owner.*panels 1/);
      await refused("dashboard", dashboard, /another owner.*panels 1/);
    });

    // Both columns are NOT NULL today; the constraint is dropped so that the comparison stays proven.
    it("a panel with no owner", async () => {
      cluster.psql(DB, "ALTER TABLE panels ALTER owner_id DROP NOT NULL;");
      const dashboard = seed.dashboard(a);
      seed.panel(dashboard, null);
      await refused("user", a, /another owner.*panels 1/);
      await refused("dashboard", dashboard, /another owner.*panels 1/);
    });

    it("a dashboard with no owner", async () => {
      cluster.psql(DB, "ALTER TABLE dashboards ALTER owner_id DROP NOT NULL;");
      await refused("dashboard", seed.dashboard(null), /has no owner/);
    });

    it("another user's panel bound to this user's output", async () => {
      const output = seed.output(seed.pipeline(a, [seed.source(a)]), a);
      seed.panel(seed.dashboard(b), b, { kind: "output", output });
      await refused("user", a, /another owner.*panels 1/);
    });

    it("another user's panel committed while the delete runs: it fails and the panel stays", async () => {
      const dashboard = seed.dashboard(a);
      const panel = id();
      const commit = await cluster.holdOpen(
        DB,
        `INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, owner_id, kind)
         VALUES ('${panel}', '${dashboard}', 'p', 't', now(), now(), '{}', '${b}', 'text');`,
      );
      // The delete takes its snapshot, then waits for the row lock the insert holds.
      const running = run("delete", "dashboard", dashboard);
      await cluster.waitFor(DB, "wait_event_type = 'Lock'");
      await commit();
      const result = await running;
      assert.equal(result.code, 1, result.stderr);
      assert.match(result.stderr, /the query failed/);
      assert.equal(count(cluster, DB, "dashboards", "id", dashboard), 1);
      assert.equal(count(cluster, DB, "panels", "id", panel), 1);
    });

    it("another user's pipeline reading this user's source, one root or two", async () => {
      const mine = seed.source(a);
      seed.pipeline(b, [mine]);
      await refused("user", a, /another record.*pipeline_roots 1/);
      const other = seed.source(a);
      seed.pipeline(b, [seed.source(b), other]);
      await refused("user", a, /another record.*pipeline_roots 2/);
    });

    it("another user's alert rule on this pipeline's output", async () => {
      const pipeline = seed.pipeline(a, [seed.source(a)]);
      seed.alert(seed.output(pipeline, a), b);
      await refused("pipeline", pipeline.id, /another owner.*alert_events 1.*alert_rules 1/);
    });

    it("a pipeline whose output still feeds a panel", async () => {
      const pipeline = seed.pipeline(a, [seed.source(a)]);
      seed.panel(seed.dashboard(a), a, { kind: "output", output: seed.output(pipeline, a) });
      await refused("pipeline", pipeline.id, /outside the pipeline list.*panels 1/);
    });

    it("a data source that still feeds a pipeline, with another root or without", async () => {
      const source = seed.source(a);
      seed.pipeline(a, [source]);
      await refused("data-source", source, /outside the data-source list.*pipeline_roots 1/);
      const second = seed.source(a);
      seed.pipeline(a, [seed.source(a), second]);
      await refused("data-source", second, /outside the data-source list.*pipeline_roots 1/);
    });
  });

  describe("linked rows come away in passes", () => {
    beforeEach(fresh);

    it("a dataset source, its pipeline and a dashboard with a form panel and an output panel", async () => {
      const owner = seed.user("person@dev.invalid");
      const source = seed.source(owner);
      const pipeline = seed.pipeline(owner, [source]);
      const output = seed.output(pipeline, owner);
      seed.alert(output, owner);
      const dashboard = seed.dashboard(owner);
      const form = seed.panel(dashboard, owner, { kind: "form" });
      seed.panel(dashboard, owner, { kind: "output", output });
      seed.datasetRow(source, form, owner);
      const left = await teardown([
        ["data-source", source],
        ["pipeline", pipeline.id],
        ["dashboard", dashboard],
      ]);
      assert.deepEqual(left, []);
      for (const table of [
        "data_sources",
        "pipelines",
        "dashboards",
        "panels",
        "dataset_rows",
        "alert_events",
      ]) {
        assert.equal(Number(cluster.psql(DB, `SELECT count(*) FROM ${table};`)), 0, table);
      }
    });

    for (const order of ["A recorded first", "B recorded first"]) {
      it(`two users interlocked one way both go, ${order}`, async () => {
        const a = seed.user();
        const b = seed.user();
        seed.panel(seed.dashboard(a), b);
        const recorded = [
          ["user", a],
          ["user", b],
        ];
        if (order === "B recorded first") recorded.reverse();
        assert.deepEqual(await teardown(recorded), []);
      });
    }

    it("a mutual interlock is refused for both and nothing changes", async () => {
      const a = seed.user();
      const b = seed.user();
      seed.panel(seed.dashboard(a), b);
      seed.panel(seed.dashboard(b), a);
      const before = fingerprint(cluster, DB);
      assert.deepEqual(
        (
          await teardown([
            ["user", a],
            ["user", b],
          ])
        ).length,
        2,
      );
      assert.equal(fingerprint(cluster, DB), before);
    });

    it("a pipeline with an alert rule and event goes", async () => {
      const owner = seed.user();
      const pipeline = seed.pipeline(owner, [seed.source(owner)]);
      const { rule, event } = seed.alert(seed.output(pipeline, owner), owner);
      await deleted("pipeline", pipeline.id);
      assert.equal(count(cluster, DB, "alert_rules", "id", rule), 0);
      assert.equal(count(cluster, DB, "alert_events", "id", event), 0);
      assert.equal(count(cluster, DB, "alert_inbox_entries", "alert_event_id", event), 0);
    });
  });

  describe("protected users", () => {
    beforeEach(fresh);
    const SYSTEM = "00000000-0000-0000-0000-000000000001";

    it("the system user, even under a throwaway address", async () => {
      cluster.psql(DB, `UPDATE users SET email = 'system@example.test' WHERE id = '${SYSTEM}';`);
      await refused("user", SYSTEM, /the system user/);
    });

    it("the owner account", async () => {
      await refused("user", seed.user("Matt@Helio.dev"), /the owner account/);
    });

    for (const email of [
      "person@gmail.com",
      "a@example.test.evil.org",
      "a@b@example.com",
      "example.com",
    ]) {
      it(`an address outside the throwaway domains: ${email}`, async () => {
        await refused("user", seed.user(email), /outside the throwaway domains/);
      });
    }

    it("example.com is a throwaway domain", async () => {
      await deleted("user", seed.user(`dd-${id()}@example.com`));
    });
  });
}
