package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.SqlTextArrays.setTextArray
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.Future

/** One dropdown cardinality question: how many distinct non-null values (capped) the node `(pipelineId, nodeStepId,
 *  explicitRootId)` holds in `column`. Same three-case node meaning as `NodeSnapshotRepository.nodeFilterFragment`. */
final case class CardinalityKey(pipelineId: String, nodeStepId: Option[String], explicitRootId: Option[String], column: String)

/** HEL-2091: the dropdown cardinality reads of one panel-list request, as ONE statement. */
private[pipelines] trait NodeSnapshotCardinalityOps { self: NodeSnapshotRepository =>

  /** `distinctValueCountCapped` for many keys at once: for every key, the number of distinct non-null `data ->> column`
   *  values of its node, capped at `capPlusOne` (so `capPlusOne` means "over the cap"). Keys are de-duplicated first; no
   *  key, no statement. Same pool and context as the per-key read (`ctx.withSystemContext`, the privileged pool).
   *
   *  Shape: the four key columns are bound as four `text[]` parameters (a constant statement text however many keys),
   *  `unnest`ed together `WITH ORDINALITY` and joined `LATERAL` to a per-key subquery that does the work
   *  `distinctValueCountCapped` does. The three node cases of `nodeFilterFragment` are three `UNION ALL` branches, each gated
   *  on the key's nullness (a One-Time Filter, so only the live branch runs) and written as that case's own plain predicate,
   *  so each key reads only its node's rows through the partial node index of that case (step id set: `pipeline_id = pid AND
   *  node_step_id = step`; else root id set: `... node_step_id IS NULL AND root_id = root`; else `... node_step_id IS NULL`),
   *  not the whole pipeline (a single `CASE` predicate would defeat those partial indexes). Then `GROUP BY` the column value
   *  under `LIMIT capPlusOne`. Column names and ids are
   *  bound values, never SQL text (HEL-1188 D6). A bound array, not a `VALUES` list, so the statement text does not grow
   *  with the key count (and a prepared plan can be reused). A NULL array element is "not set". */
  def distinctValueCountsCapped(keys: Vector[CardinalityKey], capPlusOne: Int): Future[Map[CardinalityKey, Int]] = {
    val distinctKeys = keys.distinct
    if (distinctKeys.isEmpty) Future.successful(Map.empty)
    else {
      val pipelineIds: Seq[String] = distinctKeys.map(_.pipelineId)
      val stepIds: Seq[String]     = distinctKeys.map(_.nodeStepId.orNull)
      val rootIds: Seq[String]     = distinctKeys.map(_.explicitRootId.orNull)
      val columns: Seq[String]     = distinctKeys.map(_.column)
      val query =
        sql"""SELECT k.ord, c.n
              FROM unnest($pipelineIds::text[], $stepIds::text[], $rootIds::text[], $columns::text[])
                     WITH ORDINALITY AS k(pid, step, root, col, ord)
              CROSS JOIN LATERAL (
                SELECT count(*)::int AS n FROM (
                  SELECT 1 FROM (
                    SELECT s.data FROM node_snapshots s
                    WHERE k.step IS NOT NULL AND s.pipeline_id = k.pid AND s.node_step_id = k.step
                    UNION ALL
                    SELECT s.data FROM node_snapshots s
                    WHERE k.step IS NULL AND k.root IS NOT NULL
                      AND s.pipeline_id = k.pid AND s.node_step_id IS NULL AND s.root_id = k.root
                    UNION ALL
                    SELECT s.data FROM node_snapshots s
                    WHERE k.step IS NULL AND k.root IS NULL AND s.pipeline_id = k.pid AND s.node_step_id IS NULL
                  ) u
                  WHERE (u.data ->> k.col) IS NOT NULL
                  GROUP BY (u.data ->> k.col)
                  LIMIT $capPlusOne
                ) t
              ) c"""
      ctx.withSystemContext(query.as[(Long, Int)]).map { rows =>
        val byOrdinal = rows.toMap
        distinctKeys.zipWithIndex.map { case (key, i) =>
          key -> byOrdinal.getOrElse(i + 1L, throw new IllegalStateException(s"cardinality batch returned no row for key ${i + 1}"))
        }.toMap
      }
    }
  }
}
