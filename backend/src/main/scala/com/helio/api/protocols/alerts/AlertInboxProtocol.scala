package com.helio.api.protocols.alerts

import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import com.helio.domain.model._
import com.helio.infrastructure.persistence.alerts.{AlertInboxItem, AlertInboxStatus}
import com.helio.services.alerts.{AlertInboxClaim, AlertInboxPage}
import spray.json._

final case class AlertInboxStatusResponse(unread: Int, unannounced: Int, asOf: String)

final case class AlertInboxOutputResponse(id: String, name: String, pipelineId: String)

final case class AlertInboxItemResponse(
    eventId: String,
    ruleName: String,
    severity: String,
    state: String,
    value: JsValue,
    firedAt: String,
    deliveredAt: String,
    read: Boolean,
    output: Option[AlertInboxOutputResponse]
)

final case class AlertInboxListResponse(items: Vector[AlertInboxItemResponse], nextCursor: Option[String])

final case class AlertInboxAnnounceResponse(count: Int, severity: Option[String], ruleName: Option[String])

final case class AlertInboxAnnounceRequest(since: String)

final case class AlertInboxReadAllRequest(upTo: String)

object AlertInboxStatusResponse {
  def fromDomain(status: AlertInboxStatus): AlertInboxStatusResponse =
    AlertInboxStatusResponse(status.unread, status.unannounced, status.asOf.toString)
}

object AlertInboxItemResponse {
  def fromDomain(item: AlertInboxItem): AlertInboxItemResponse =
    AlertInboxItemResponse(
      eventId     = item.eventId,
      ruleName    = item.ruleName,
      severity    = Severity.asString(item.severity),
      state       = AlertEventState.asString(item.state),
      value       = item.value,
      firedAt     = item.firedAt.toString,
      deliveredAt = item.deliveredAt.toString,
      read        = item.read,
      output      = item.output.map(o => AlertInboxOutputResponse(o.id, o.name, o.pipelineId))
    )
}

object AlertInboxListResponse {
  def fromDomain(page: AlertInboxPage): AlertInboxListResponse =
    AlertInboxListResponse(page.items.map(AlertInboxItemResponse.fromDomain), page.nextCursor)
}

object AlertInboxAnnounceResponse {
  def fromDomain(claim: AlertInboxClaim): AlertInboxAnnounceResponse =
    AlertInboxAnnounceResponse(claim.count, claim.severity.map(Severity.asString), claim.ruleName)
}

trait AlertInboxProtocol extends SprayJsonSupport with DefaultJsonProtocol {
  implicit val alertInboxStatusResponseFormat: RootJsonFormat[AlertInboxStatusResponse]     = jsonFormat3(AlertInboxStatusResponse.apply)
  implicit val alertInboxOutputResponseFormat: RootJsonFormat[AlertInboxOutputResponse]     = jsonFormat3(AlertInboxOutputResponse.apply)
  implicit val alertInboxItemResponseFormat: RootJsonFormat[AlertInboxItemResponse]         = jsonFormat9(AlertInboxItemResponse.apply)
  implicit val alertInboxListResponseFormat: RootJsonFormat[AlertInboxListResponse]         = jsonFormat2(AlertInboxListResponse.apply)
  implicit val alertInboxAnnounceResponseFormat: RootJsonFormat[AlertInboxAnnounceResponse] = jsonFormat3(AlertInboxAnnounceResponse.apply)
  implicit val alertInboxAnnounceRequestFormat: RootJsonFormat[AlertInboxAnnounceRequest]   = jsonFormat1(AlertInboxAnnounceRequest.apply)
  implicit val alertInboxReadAllRequestFormat: RootJsonFormat[AlertInboxReadAllRequest]     = jsonFormat1(AlertInboxReadAllRequest.apply)
}
