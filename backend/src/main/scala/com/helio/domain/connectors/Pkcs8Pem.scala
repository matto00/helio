package com.helio.domain.connectors

import java.security.spec.PKCS8EncodedKeySpec
import java.security.{KeyFactory, PrivateKey}
import java.util.Base64
import scala.util.Try

/** The PKCS#8 decode shared by the two stored private keys (BigQuery's service-account key and Snowflake's key pair): the base64 between the
 *  `PRIVATE KEY` lines, read by `algorithm`'s key factory. `None` for anything it cannot read. */
private[connectors] object Pkcs8Pem {

  val Begin: String = "-----BEGIN PRIVATE KEY-----"
  val End: String   = "-----END PRIVATE KEY-----"

  def privateKey(pem: String, algorithm: String = "RSA"): Option[PrivateKey] = Try {
    val body = pem.replace(Begin, "").replace(End, "").replaceAll("\\s", "")
    KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder.decode(body)))
  }.toOption
}
