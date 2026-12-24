package com.helio.domain.engine

/** HEL-2239 D4: lets a caller of `PipelineAnalyzeService.analyzeNodes` charge each node's derived column list as that node is projected, not after the
 *  whole walk: a long chain of `rename` or `cast` steps over a wide source would otherwise be built in full before anything was refused. `node` runs
 *  `infer` for one enabled node and returns its result unchanged. An implementation refuses by throwing [[ProjectionRefused]]. */
trait ProjectionMeter {
  def node(op: String, input: Vector[SchemaField])(infer: => (Vector[SchemaField], Option[String])): (Vector[SchemaField], Option[String])
}

object ProjectionMeter {

  /** The walk exactly as it was: nothing is charged. */
  val Unmetered: ProjectionMeter = new ProjectionMeter {
    def node(op: String, input: Vector[SchemaField])(infer: => (Vector[SchemaField], Option[String])): (Vector[SchemaField], Option[String]) = infer
  }
}

/** A derived column list did not fit; `message` is the rows pool's refusal text (busy or too wide). */
final class ProjectionRefused(val message: String) extends RuntimeException(message, null, false, false)
