package com.helio.domain.connectors

import org.apache.pekko.http.scaladsl.model.Uri
import spray.json._

import java.net.URI
import scala.util.Try

/** HEL-595 D1: the field validators of a sign-in block, shared by the two types that have one (HEL-2275). A message names a field or a
 *  key, never a value. `block` is the block's `config` key, and `authType` the type it belongs to. */
private[connectors] final class SignInFieldRules(authType: String, block: String) {

  private val MaxUrl      = 2048
  private val MaxClientId = 512
  private val MaxScope    = 2048

  private val prefix = s"config.$block"

  def unknownKey(keys: Iterable[String], allowed: Set[String], under: String): Either[String, Unit] =
    keys.toVector.sorted.find(!allowed(_)).map(k => s"$under$k is not accepted for authType '$authType'").toLeft(())

  def scheme(url: String): Option[String] = Try(new URI(url)).toOption.flatMap(u => Option(u.getScheme)).map(_.toLowerCase)

  def string(value: JsObject, key: String): Either[String, Option[String]] = value.fields.get(key) match {
    case None              => Right(None)
    case Some(JsString(s)) => Right(Some(s))
    case Some(_)           => Left(s"$prefix.$key must be a string")
  }

  def required(value: JsObject, key: String): Either[String, String] =
    string(value, key).flatMap(_.map(_.trim).filter(_.nonEmpty).toRight(s"$prefix.$key is required"))

  /** An absolute URL of an allowed scheme with a printable origin and no user-info or fragment; no query either unless `queryAllowed`. */
  def url(value: JsObject, key: String, allowedSchemes: Set[String], queryAllowed: Boolean): Either[String, String] =
    required(value, key).flatMap { url =>
      val parsed = Try(new URI(url)).toOption.filter(u => u.isAbsolute && u.getHost != null)
      if (url.length > MaxUrl) Left(s"$prefix.$key must be at most $MaxUrl characters")
      else if (!scheme(url).exists(allowedSchemes)) Left(s"$prefix.$key must be an absolute https URL")
      else if (SecretDestination.printableOrigin(url).isEmpty ||
        !parsed.exists(u => u.getRawUserInfo == null && (queryAllowed || u.getRawQuery == null) && u.getRawFragment == null))
        Left(s"$prefix.$key must have a host and no user-info, ${if (queryAllowed) "or" else "query or"} fragment")
      else Right(url)
    }

  def clientId(value: JsObject): Either[String, String] =
    string(value, "clientId").flatMap {
      case Some(id) if id.nonEmpty && id.length <= MaxClientId && id.forall(c => c >= ' ' && c <= '~') => Right(id)
      case _ => Left(s"$prefix.clientId must be 1 to $MaxClientId printable ASCII characters")
    }

  /** RFC 6749 section 3.3: tokens of `%x21 / %x23-5B / %x5D-7E`, separated by single spaces. */
  def scope(value: JsObject): Either[String, Option[String]] =
    string(value, "scope").flatMap { raw =>
      raw.map(_.trim).filter(_.nonEmpty) match {
        case None => Right(None)
        case Some(s) =>
          val valid = s.length <= MaxScope && s.split(" ", -1).forall(t => t.nonEmpty && t.forall(c => c >= '!' && c <= '~' && c != '"' && c != '\\'))
          Either.cond(valid, Some(s), s"$prefix.scope must be at most $MaxScope characters of scope names separated by single spaces")
      }
    }

  def clientAuth(value: JsObject): Either[String, String] =
    string(value, "clientAuth").flatMap {
      case None                                                                                   => Right(ClientCredentialsSettings.Basic)
      case Some(a) if a == ClientCredentialsSettings.Basic || a == ClientCredentialsSettings.Body => Right(a)
      case Some(_) => Left(s"$prefix.clientAuth must be 'basic' or 'body'")
    }

  /** HEL-595: the base URL the token is sent to. */
  def baseUrl(url: String, allowedSchemes: Set[String]): Either[String, Unit] =
    for {
      _ <- Either.cond(scheme(url).exists(allowedSchemes), (), "baseUrl must be https for this authType")
      _ <- Either.cond(!SignInFieldRules.hasUserInfo(url), (), ClientCredentialsRules.BaseUrlUserInfo)
      // HEL-595 D7: whoever enters the secret is shown the origins, so each must be printable.
      _ <- Either.cond(SecretDestination.printableOrigin(url).isDefined, (), "baseUrl must be an absolute URL with a host")
    } yield ()
}

private[connectors] object SignInFieldRules {

  /** `https://api.vendor.example@other.example` reads like the wrong host wherever it is shown. */
  def hasUserInfo(url: String): Boolean =
    Try(new URI(url)).toOption.flatMap(u => Option(u.getRawAuthority)).exists(_.contains('@')) ||
      Try(Uri(url)).toOption.exists(_.authority.userinfo.nonEmpty)
}
