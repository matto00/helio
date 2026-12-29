package com.helio.domain.connectors

import spray.json._

/** HEL-595 D1: the sign-in settings of an `oauth2_client_credentials` Connector, stored as `config.clientCredentials`. The client secret is
 *  never here: it is the Connector's encrypted credential. */
final case class ClientCredentialsSettings(tokenUrl: String, clientId: String, scope: Option[String], clientAuth: String) extends SignInSettings {

  def authType: String          = ClientCredentialsRules.AuthType
  def configKey: String         = "clientCredentials"
  def addresses: Vector[String] = Vector(tokenUrl)

  def toJson: JsObject = JsObject(
    Map[String, JsValue]("tokenUrl" -> JsString(tokenUrl), "clientId" -> JsString(clientId), "clientAuth" -> JsString(clientAuth)) ++
      scope.map("scope" -> JsString(_))
  )
}

object ClientCredentialsSettings {

  val Basic = "basic"
  val Body  = "body"

  /** A stored block, read without the write-time rules; `None` when it is incomplete (the read then fails with a fixed message). */
  def fromStored(value: JsValue): Option[ClientCredentialsSettings] = value match {
    case JsObject(fields) =>
      def text(key: String): Option[String] = fields.get(key).collect { case JsString(s) if s.nonEmpty => s }
      for {
        tokenUrl <- text("tokenUrl")
        clientId <- text("clientId")
        auth     <- fields.get("clientAuth").fold[Option[String]](Some(Basic))(_ => text("clientAuth").filter(a => a == Basic || a == Body))
      } yield ClientCredentialsSettings(tokenUrl, clientId, text("scope"), auth)
    case _ => None
  }
}
