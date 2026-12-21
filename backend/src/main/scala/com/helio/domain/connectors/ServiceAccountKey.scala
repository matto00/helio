package com.helio.domain.connectors

import spray.json._

import java.security.{KeyFactory, PrivateKey}
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import scala.util.Try

/** HEL-527: the validated fields of a Google service-account JSON key, and nothing else. The key file also names a `token_uri` and a
 *  `universe_domain`; the google-auth library's `fromStream` would honour them (an SSRF outside the egress guard), so the connector never
 *  hands it the raw file: it builds its credentials from these fields and pins the token endpoint (see [[BigQueryConnectorDriver]]).
 *
 *  `toString` is redacted: a key must not reach a log line or an error through string interpolation. */
final class ServiceAccountKey private (
    val clientEmail: String,
    val privateKey: PrivateKey,
    val privateKeyId: Option[String],
    val projectId: Option[String]
) {
  override def toString: String = "ServiceAccountKey(<redacted>)"
}

object ServiceAccountKey {

  val TokenUri: String       = "https://oauth2.googleapis.com/token"
  val UniverseDomain: String = "googleapis.com"

  /** The one message of every refusal: it names what is wrong with the key in general terms and never quotes any of it. */
  val Malformed: String = "The service-account key is not a valid Google service-account JSON key"
  val ForeignEndpoint: String = "The service-account key names a token endpoint or universe domain other than Google's; only a standard Google key is accepted"

  private def text(obj: JsObject, name: String): Option[String] = obj.fields.get(name).collect { case JsString(s) => s }

  /** Validates `raw`: a JSON object with `type` `service_account`, a non-empty `client_email`, a `private_key` that parses as a PKCS#8 RSA
   *  key, a `token_uri` absent or exactly [[TokenUri]] and a `universe_domain` absent or [[UniverseDomain]]. Every `Left` is input-free. */
  def parse(raw: String): Either[String, ServiceAccountKey] =
    Try(raw.parseJson).toOption.collect { case o: JsObject => o }.toRight(Malformed).flatMap { obj =>
      val foreign = text(obj, "token_uri").exists(_ != TokenUri) || text(obj, "universe_domain").exists(_ != UniverseDomain) ||
        (obj.fields.get("token_uri").exists(!_.isInstanceOf[JsString])) || (obj.fields.get("universe_domain").exists(!_.isInstanceOf[JsString]))
      if (text(obj, "type").contains("service_account") && foreign) Left(ForeignEndpoint)
      else
        for {
          _      <- Either.cond(text(obj, "type").contains("service_account"), (), Malformed)
          email  <- text(obj, "client_email").map(_.trim).filter(_.nonEmpty).toRight(Malformed)
          pem    <- text(obj, "private_key").filter(_.nonEmpty).toRight(Malformed)
          pk     <- parsePkcs8(pem).toRight(Malformed)
        } yield new ServiceAccountKey(email, pk, text(obj, "private_key_id"), text(obj, "project_id"))
    }

  private def parsePkcs8(pem: String): Option[PrivateKey] = Try {
    val body = pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "").replaceAll("\\s", "")
    KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder.decode(body)))
  }.toOption
}
