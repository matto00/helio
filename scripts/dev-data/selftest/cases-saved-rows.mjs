// node_snapshots has no foreign key to pipelines, so no cascade removes a pipeline's saved rows.
import assert from "node:assert/strict";
import { beforeEach, describe, it } from "node:test";
import { cli, freshDb, LANE_DB as DB } from "./harness.mjs";
import { id, seeder } from "./seeds.mjs";

export function savedRowCases(context) {
  describe("a deleted pipeline's saved rows", () => {
    let cluster;
    let seed;
    beforeEach(() => {
      cluster = context.cluster;
      freshDb(cluster, DB);
      seed = seeder(cluster, DB);
    });

    /** A pipeline with one saved row under its root and one under a step. */
    function pipelineWithRows(owner) {
      const pipeline = seed.pipeline(owner, [seed.source(owner)]);
      const step = seed.add("pipeline_steps", {
        id: id(),
        pipeline_id: pipeline.id,
        position: 0,
        op: "filter",
        config: "{}",
        root_id: pipeline.roots[0],
      });
      const row = { pipeline_id: pipeline.id, row_index: 0, data: "{}" };
      seed.add("node_snapshots", { ...row, root_id: pipeline.roots[0] });
      seed.add("node_snapshots", { ...row, node_step_id: step });
      return pipeline;
    }

    const savedRows = ({ id: pipeline }) =>
      cluster.psql(DB, `SELECT count(*) FROM node_snapshots WHERE pipeline_id = '${pipeline}';`);

    async function remove(kind, rowId) {
      const result = await cli(cluster, "delete", kind, `${DB}/${rowId}`);
      assert.equal(result.code, 0, result.stderr);
    }

    it("pipeline: its rows go, another pipeline's stay", async () => {
      const owner = seed.user();
      const [doomed, kept] = [pipelineWithRows(owner), pipelineWithRows(owner)];
      await remove("pipeline", doomed.id);
      assert.equal(savedRows(doomed), "0");
      assert.equal(savedRows(kept), "2");
    });

    it("user: the rows of every pipeline the user owns go, another user's stay", async () => {
      const [owner, other] = [seed.user(), seed.user()];
      const doomed = [pipelineWithRows(owner), pipelineWithRows(owner)];
      const kept = pipelineWithRows(other);
      await remove("user", owner);
      assert.deepEqual(doomed.map(savedRows), ["0", "0"]);
      assert.equal(savedRows(kept), "2");
    });

    it("a refused delete keeps them", async () => {
      const [owner, other] = [seed.user(), seed.user()];
      const pipeline = pipelineWithRows(owner);
      seed.alert(seed.output(pipeline, owner), other);
      const result = await cli(cluster, "delete", "pipeline", `${DB}/${pipeline.id}`);
      assert.equal(result.code, 2, result.stderr);
      assert.equal(savedRows(pipeline), "2");
    });
  });
}
