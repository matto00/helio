package com.helio.api.protocols.pipelines

import spray.json._

/** HEL-2276: the bodies of `POST /api/run-events` and `POST /api/run-reads`, read from raw JSON so that an unknown key, a
 *  wrong type or a number that is not a whole number is refused rather than ignored or rounded.
 *  `schemas/pipelines/run-events-request` and `run-reads-request` state the same shapes. */
final case class RunEventsRequest(pipelineIds: Vector[String])

/** One read of a joint request: exactly the five single `GET`s a finished run makes a page repeat. */
sealed trait RunRead
final case class RowsRead(outputId: String, offset: Int, limit: Int, sort: Option[String], filter: Option[String]) extends RunRead
final case class OutputMetaRead(outputId: String) extends RunRead
final case class OutputHistoryRead(outputId: String) extends RunRead
final case class OutputInsightRead(outputId: String) extends RunRead
final case class PipelineSummaryRead(pipelineId: String) extends RunRead

final case class RunReadsRequest(reads: Vector[RunRead])

object RunSharingRequests {
  val MaxIds: Int      = 100
  val MaxReads: Int    = 100
  val MaxRowLimit: Int = 200

  // Nothing that could change the meaning of a path: no slash, dot, `%` or query character.
  private val Id = "[A-Za-z0-9-]{1,64}".r

  private def validId(id: String): Boolean = Id.matches(id)

  private def onlyKey(json: JsValue, key: String): Either[String, Vector[JsValue]] = json match {
    case JsObject(fields) if fields.keySet == Set(key) =>
      fields(key) match {
        case JsArray(items) => Right(items)
        case _              => Left(s"'$key' must be an array")
      }
    case _ => Left(s"The body must be an object with only '$key'")
  }

  def events(json: JsValue): Either[String, RunEventsRequest] =
    onlyKey(json, "pipelineIds").flatMap { items =>
      val ids = items.collect { case JsString(id) if validId(id) => id }
      if (items.isEmpty || items.size > MaxIds) Left(s"'pipelineIds' must hold 1 to $MaxIds ids")
      else if (ids.size != items.size) Left("'pipelineIds' holds a value that is not an id")
      else if (ids.distinct.size != ids.size) Left("'pipelineIds' must not repeat an id")
      else Right(RunEventsRequest(ids))
    }

  def reads(json: JsValue): Either[String, RunReadsRequest] =
    onlyKey(json, "reads").flatMap { items =>
      if (items.isEmpty || items.size > MaxReads) Left(s"'reads' must hold 1 to $MaxReads reads")
      else {
        val parsed = items.map(read)
        parsed.indexWhere(_.isEmpty) match {
          case -1 => Right(RunReadsRequest(parsed.flatten))
          case at => Left(s"Read $at is malformed")
        }
      }
    }

  private def read(json: JsValue): Option[RunRead] = json match {
    case JsObject(fields) =>
      def keys(required: String*)(optional: String*): Boolean =
        required.forall(fields.contains) && fields.keySet.subsetOf((required ++ optional).toSet + "kind")
      def id(key: String): Option[String] = fields.get(key).collect { case JsString(v) if validId(v) => v }
      def int(key: String): Option[Int]   = fields.get(key).collect { case JsNumber(n) if n.isValidInt => n.toInt }
      // Absent is `Some(None)`; anything but a string is malformed.
      def text(key: String): Option[Option[String]] = fields.get(key) match {
        case None              => Some(None)
        case Some(JsString(v)) => Some(Some(v))
        case Some(_)           => None
      }
      fields.get("kind") match {
        case Some(JsString("rows")) if keys("outputId", "offset", "limit")("sort", "filter") =>
          for {
            output <- id("outputId")
            offset <- int("offset")
            limit  <- int("limit") if limit <= MaxRowLimit
            sort   <- text("sort")
            filter <- text("filter")
          } yield RowsRead(output, offset, limit, sort, filter)
        case Some(JsString("output")) if keys("outputId")()     => id("outputId").map(OutputMetaRead)
        case Some(JsString("history")) if keys("outputId")()    => id("outputId").map(OutputHistoryRead)
        case Some(JsString("insight")) if keys("outputId")()    => id("outputId").map(OutputInsightRead)
        case Some(JsString("pipeline")) if keys("pipelineId")() => id("pipelineId").map(PipelineSummaryRead)
        case _                                                  => None
      }
    case _ => None
  }
}
