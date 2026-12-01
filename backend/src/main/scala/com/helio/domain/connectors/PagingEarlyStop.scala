package com.helio.domain.connectors

import spray.json._
import spray.json.DefaultJsonProtocol._

/** HEL-1901: a paged REST read that stopped after page one without an error. Only the facts are stored anywhere; the
 *  user-facing [[message]] is composed here on every read, so a wording change reaches every stored entry. */
final case class PagingEarlyStop(
    reason: String,
    rowsRead: Long,
    requestedPageSize: Option[Int] = None,
    returnedPageSize: Option[Int] = None,
    path: Option[String] = None
) {
  def message: String = reason match {
    case PagingEarlyStop.PageSizeClamped =>
      val returned  = returnedPageSize.getOrElse(rowsRead.toInt)
      val requested = requestedPageSize.fold("")(_.toString)
      s"Paging stopped after page 1: the server returned $returned rows when $requested were requested, but more rows exist. " +
        s"The server likely limits page size to $returned; set pageSize (or limit) to $returned or lower."
    case _ =>
      s"Paging stopped after page 1: ${path.getOrElse("the next-page path")} was not found in the response, but the response indicates more pages. Check the next-page path."
  }

  /** The persisted facts (no message). */
  def toFacts: JsObject = JsObject(
    Map[String, JsValue]("reason" -> JsString(reason), "rowsRead" -> JsNumber(rowsRead)) ++
      requestedPageSize.map(n => "requestedPageSize" -> (JsNumber(n): JsValue)) ++
      returnedPageSize.map(n => "returnedPageSize" -> (JsNumber(n): JsValue)) ++
      path.map(p => "path" -> (JsString(p): JsValue))
  )
}

object PagingEarlyStop {
  val PageSizeClamped = "page_size_clamped"
  val NextPathMissing = "next_path_missing"

  /** Inverse of [[PagingEarlyStop.toFacts]]; throws on a malformed object (callers wrap it in `Try`). */
  def fromFacts(o: JsObject): PagingEarlyStop = {
    val f = o.fields
    val reason = f("reason").convertTo[String]
    require(reason == PageSizeClamped || reason == NextPathMissing, s"unknown paging stop reason '$reason'")
    PagingEarlyStop(
      reason,
      f("rowsRead").convertTo[Long],
      f.get("requestedPageSize").map(_.convertTo[Int]),
      f.get("returnedPageSize").map(_.convertTo[Int]),
      f.get("path").map(_.convertTo[String])
    )
  }
}

/** The outcome of a paged read's page-one check. `Inconclusive` (a probe that failed, timed out or was not issued)
 *  neither sets nor clears a source warning. */
sealed trait PagingCheck
object PagingCheck {
  case object Clean                              extends PagingCheck
  final case class Stopped(stop: PagingEarlyStop) extends PagingCheck
  case object Inconclusive                       extends PagingCheck
}
