package com.helio.api.routes.pipelines

import com.helio.api.protocols.pipelines.{RowsRead, RunRead}
import com.helio.domain.model.PipelineId
import com.helio.infrastructure.persistence.pipelines.SnapshotNode

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2276 D13: what a joint request costs the read budget. */
object JointReadPrice {

  /** A sorted or filtered rows read counts as one more read for each full this many saved rows. */
  val RowsPerRead: Long = 10000L

  /** The three lookups a price needs; only a request with a sorted or filtered rows read makes any. */
  final case class Lookups(
      nodes: Set[String] => Future[Map[String, SnapshotNode]],
      accessible: Set[PipelineId] => Future[Set[PipelineId]],
      sizes: Set[SnapshotNode] => Future[Map[SnapshotNode, Long]]
  )

  /** The Output a read is weighed by: a rows read with a sort or a filter. */
  private def weighed(read: RunRead): Option[String] = read match {
    case RowsRead(outputId, _, _, sort, filter) if sort.isDefined || filter.isDefined => Some(outputId)
    case _                                                                            => None
  }

  /** One for each read, plus one for each full [[RowsPerRead]] saved rows behind a sorted or filtered rows read. Only an
   *  Output on a pipeline the caller can access is weighed, so a price never tells the size of anything else. */
  def of(reads: Vector[RunRead], lookups: Lookups)(implicit ec: ExecutionContext): Future[Int] = {
    val large = reads.flatMap(weighed)
    if (large.isEmpty) Future.successful(reads.size)
    else
      for {
        nodes <- lookups.nodes(large.toSet)
        seen  <- lookups.accessible(nodes.values.map(n => PipelineId(n.pipelineId)).toSet)
        mine   = nodes.filter { case (_, node) => seen(PipelineId(node.pipelineId)) }
        sizes <- lookups.sizes(mine.values.toSet)
      } yield reads.size + large.map { id =>
        mine.get(id).flatMap(sizes.get).fold(0)(rows => (rows / RowsPerRead).toInt)
      }.sum
  }
}
