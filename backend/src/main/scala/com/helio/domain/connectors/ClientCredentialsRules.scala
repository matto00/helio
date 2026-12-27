package com.helio.domain.connectors

import com.helio.domain.model.DataSourceKind
import org.apache.pekko.http.scaladsl.model.Uri
import spray.json._

import java.net.URI
import scala.util.Try

/** HEL-595 D1: what an `oauth2_client_credentials` config must look like. The one validator of create, pending create and re-keying. Pure:
 *  the egress check of the URLs is the caller's. A message names a field or a key, never a value. */
object ClientCredentialsRules {

  val AuthType: String = ConnectorAuthType.OAuth2ClientCredentials.wire

  /** Production allows `https` only; a spec passes `http` too, to point at a loopback fake. */
  val HttpsOnly: Set[String] = Set("https")

  private val ConfigKeys = Set("authType", "clientCredentials", "defaultHeaders", "brand", "implicit")
  private val BlockKeys  = Set("tokenUrl", "clientId", "scope", "clientAuth")

  private val MaxTokenUrl = 2048
  private val MaxClientId = 512
  private val MaxScope    = 2048

  /** `config` with its block normalised, and that block. */
  final case class Validated(config: JsObject, settings: ClientCredentialsSettings)

  def isClientCredentials(config: JsObject): Boolean = config.fields.get("authType").contains(JsString(AuthType))

  /** True when `config` is this object's business: it names the type, or carries the block (which only this type may). */
  def concerns(config: JsObject): Boolean = isClientCredentials(config) || config.fields.contains("clientCredentials")

  def validate(kind: String, baseUrl: String, config: JsObject, allowedSchemes: Set[String] = HttpsOnly): Either[String, Validated] =
    for {
      _        <- Either.cond(isClientCredentials(config), (), s"config.clientCredentials requires config.authType '$AuthType'")
      _        <- Either.cond(kind == DataSourceKind.RestApi, (), s"authType '$AuthType' requires a '${DataSourceKind.RestApi}' connector")
      _        <- unknownKey(config.fields.keys, ConfigKeys, "config.")
      block    <- config.fields.get("clientCredentials").collect { case o: JsObject => o }.toRight("config.clientCredentials must be an object")
      _        <- unknownKey(block.fields.keys, BlockKeys, "config.clientCredentials.")
      _        <- Either.cond(scheme(baseUrl).exists(allowedSchemes), (), "baseUrl must be https for this authType")
      _        <- Either.cond(!hasUserInfo(baseUrl), (), BaseUrlUserInfo)
      // HEL-595 D7: whoever enters the secret is shown both origins, so both must be printable.
      _        <- Either.cond(SecretDestination.printableOrigin(baseUrl).isDefined, (), "baseUrl must be an absolute URL with a host")
      tokenUrl <- tokenUrlOf(block, allowedSchemes)
      clientId <- clientIdOf(block)
      scope    <- scopeOf(block)
      auth     <- clientAuthOf(block)
    } yield {
      val settings = ClientCredentialsSettings(tokenUrl, clientId, scope, auth)
      Validated(JsObject(config.fields + ("clientCredentials" -> settings.toJson)), settings)
    }

  val BaseUrlUserInfo: String = "baseUrl must have no user-info for this authType"

  /** `https://api.vendor.example@other.example` reads like the wrong host wherever it is shown. */
  def hasUserInfo(url: String): Boolean =
    Try(new URI(url)).toOption.flatMap(u => Option(u.getRawAuthority)).exists(_.contains('@')) ||
      Try(Uri(url)).toOption.exists(_.authority.userinfo.nonEmpty)

  private def unknownKey(keys: Iterable[String], allowed: Set[String], prefix: String): Either[String, Unit] =
    keys.toVector.sorted.find(!allowed(_)).map(k => s"$prefix$k is not accepted for authType '$AuthType'").toLeft(())

  private def scheme(url: String): Option[String] = Try(new URI(url)).toOption.flatMap(u => Option(u.getScheme)).map(_.toLowerCase)

  private def string(block: JsObject, key: String): Either[String, Option[String]] = block.fields.get(key) match {
    case None              => Right(None)
    case Some(JsString(s)) => Right(Some(s))
    case Some(_)           => Left(s"config.clientCredentials.$key must be a string")
  }

  private def required(block: JsObject, key: String): Either[String, String] =
    string(block, key).flatMap(_.map(_.trim).filter(_.nonEmpty).toRight(s"config.clientCredentials.$key is required"))

  private def tokenUrlOf(block: JsObject, allowedSchemes: Set[String]): Either[String, String] =
    required(block, "tokenUrl").flatMap { url =>
      val parsed = Try(new URI(url)).toOption.filter(u => u.isAbsolute && u.getHost != null)
      if (url.length > MaxTokenUrl) Left(s"config.clientCredentials.tokenUrl must be at most $MaxTokenUrl characters")
      else if (!scheme(url).exists(allowedSchemes)) Left("config.clientCredentials.tokenUrl must be an absolute https URL")
      else if (SecretDestination.printableOrigin(url).isEmpty || !parsed.exists(u => u.getRawUserInfo == null && u.getRawQuery == null && u.getRawFragment == null))
        Left("config.clientCredentials.tokenUrl must have a host and no user-info, query or fragment")
      else Right(url)
    }

  private def clientIdOf(block: JsObject): Either[String, String] =
    string(block, "clientId").flatMap {
      case Some(id) if id.nonEmpty && id.length <= MaxClientId && id.forall(c => c >= ' ' && c <= '~') => Right(id)
      case _ => Left(s"config.clientCredentials.clientId must be 1 to $MaxClientId printable ASCII characters")
    }

  /** RFC 6749 section 3.3: tokens of `%x21 / %x23-5B / %x5D-7E`, separated by single spaces. */
  private def scopeOf(block: JsObject): Either[String, Option[String]] =
    string(block, "scope").flatMap { raw =>
      raw.map(_.trim).filter(_.nonEmpty) match {
        case None => Right(None)
        case Some(s) =>
          val valid = s.length <= MaxScope && s.split(" ", -1).forall(t => t.nonEmpty && t.forall(c => c >= '!' && c <= '~' && c != '"' && c != '\\'))
          Either.cond(valid, Some(s), s"config.clientCredentials.scope must be at most $MaxScope characters of scope names separated by single spaces")
      }
    }

  private def clientAuthOf(block: JsObject): Either[String, String] =
    string(block, "clientAuth").flatMap {
      case None                                                                                   => Right(ClientCredentialsSettings.Basic)
      case Some(a) if a == ClientCredentialsSettings.Basic || a == ClientCredentialsSettings.Body => Right(a)
      case Some(_) => Left("config.clientCredentials.clientAuth must be 'basic' or 'body'")
    }
}
