package com.helio.domain.engine

import com.helio.domain.model.DataSourceKind

/** HEL-2258 D6: what a pipeline may not contain while its schedule is live. Pure; the callers gather the input.
 *  Anything not classified here is refused. */
object LiveScheduleRules {

  val MaxSteps: Int = 20
  val MaxRows: Long = 1000L
  /** D17: the rows of all saved tables of the pipeline together, as the database stores them (1 MB). */
  val MaxSavedBytes: Long = 1048576L
  /** The stored row figure of a pipeline whose last refused read was too large to count: over any limit, and not a number
   *  anyone measured, so no message quotes it. */
  val SourceTooLarge: Long = Long.MaxValue

  /** Hand-written on purpose: a new source kind must be put on one side (`LiveScheduleRulesSpec`). */
  val AllowedSourceKinds: Set[String] = Set("rest_api", "sql", "twitch", "csv", "text", "pdf", "image", "dataset", "webhook")
  val RefusedSourceKinds: Set[String] = Set("bigquery", "snowflake", "gcs", "s3")

  /** @param stepOps the ops of the ENABLED steps
   *  @param rootSourceKinds the kind of every root source
   *  @param stepSourceKinds the kind of every source an enabled join, union or lookup reads
   *  @param maxRows the largest number of rows any source read, step or result held; `None` = not known
   *  @param savedBytes the bytes the saved rows take now; 0 when nothing is saved, or when the row limit already refuses */
  final case class Input(
      stepOps: Seq[String], rootSourceKinds: Seq[String], stepSourceKinds: Seq[String], maxRows: Option[Long], savedBytes: Long = 0L
  )

  final case class Reason(code: String, detail: String)

  def check(input: Input): Vector[Reason] = {
    val steps = input.stepOps.distinct.toVector.flatMap(stepReason)
    val count =
      if (input.stepOps.size > MaxSteps)
        Vector(Reason("too-many-steps", s"The pipeline has ${input.stepOps.size} enabled steps; a live schedule allows $MaxSteps."))
      else Vector.empty
    val sources = (input.rootSourceKinds ++ input.stepSourceKinds).map(DataSourceKind.canonicalize).distinct.toVector.flatMap(sourceReason)
    steps ++ count ++ sources ++ input.maxRows.toVector.flatMap(rowReason) ++ dataReason(input.savedBytes)
  }

  /** The data rule alone. The size is rounded up, so one byte over never reads as "1.0 MB". */
  private def dataReason(savedBytes: Long): Option[Reason] =
    if (savedBytes <= MaxSavedBytes) None
    else {
      val megabytes = (BigDecimal(savedBytes) / MaxSavedBytes).setScale(1, BigDecimal.RoundingMode.CEILING)
      Some(Reason("too-much-data",
        s"The pipeline saves $megabytes MB per run; a live schedule allows 1 MB. After reducing the rows or columns, run the pipeline once."))
    }

  /** The row rule alone. */
  def rowReason(maxRows: Long): Option[Reason] =
    if (maxRows == SourceTooLarge)
      Some(Reason("source-too-large", "A source of the pipeline is too large to read. After reducing it, run the pipeline once."))
    else if (maxRows > MaxRows)
      Some(Reason("too-many-rows", s"The pipeline held $maxRows rows; a live schedule allows $MaxRows. After reducing the rows, run the pipeline once."))
    else None

  private def stepReason(op: String): Option[Reason] =
    if (PipelineCostEstimator.AiOps.contains(op)) Some(Reason("ai-step", s"An AI step ('$op') cannot run on a live schedule."))
    else if (PipelineCostEstimator.WriteBackOps.contains(op)) Some(Reason("writeback-step", s"A step that writes back to a source ('$op') cannot run on a live schedule."))
    else if (PipelineCostEstimator.ContentConversionOps.contains(op)) Some(Reason("content-conversion", s"A content conversion step ('$op') cannot run on a live schedule."))
    else if (PipelineCostEstimator.CheapOps.contains(op)) None
    else Some(Reason("unclassified-op", s"The step '$op' cannot run on a live schedule."))

  private def sourceReason(kind: String): Option[Reason] =
    if (AllowedSourceKinds.contains(kind)) None
    else Some(Reason("source-kind", s"A '$kind' source cannot be read by a live schedule."))
}
