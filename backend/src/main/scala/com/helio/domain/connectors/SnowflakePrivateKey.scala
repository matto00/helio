package com.helio.domain.connectors

import spray.json.{JsNumber, JsObject, JsString}

import java.nio.charset.StandardCharsets
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.RSAPublicKeySpec
import java.security.{KeyFactory, MessageDigest, PrivateKey, Signature}
import java.time.Instant
import java.util.{Base64, Locale}

/** HEL-542 D7: a user's Snowflake private key. It signs the short-lived token each request carries and is never sent anywhere. `toString` is
 *  redacted, so the key cannot reach a log line or an error through string interpolation. */
final class SnowflakePrivateKey private (key: PrivateKey, val fingerprint: String) {

  override def toString: String = "SnowflakePrivateKey(<redacted>)"

  /** An RS256 JWT for `account` and `user`, valid for [[SnowflakePrivateKey.TokenSeconds]] from `now`. */
  def jwt(account: SnowflakeAccount, user: String, now: Instant): String = {
    val subject = s"${account.jwtName}.${user.toUpperCase(Locale.ROOT)}"
    val header  = JsObject("alg" -> JsString("RS256"), "typ" -> JsString("JWT"))
    val claims = JsObject(
      "iss" -> JsString(s"$subject.$fingerprint"), "sub" -> JsString(subject),
      "iat" -> JsNumber(now.getEpochSecond), "exp" -> JsNumber(now.getEpochSecond + SnowflakePrivateKey.TokenSeconds)
    )
    val encoder  = Base64.getUrlEncoder.withoutPadding()
    def part(o: JsObject) = encoder.encodeToString(o.compactPrint.getBytes(StandardCharsets.UTF_8))
    val signing  = s"${part(header)}.${part(claims)}"
    val signer   = Signature.getInstance("SHA256withRSA")
    signer.initSign(key)
    signer.update(signing.getBytes(StandardCharsets.US_ASCII))
    s"$signing.${encoder.encodeToString(signer.sign())}"
  }
}

object SnowflakePrivateKey {

  val TokenSeconds: Long  = 300L
  private val MinBits     = 2048
  private val MaxPemChars = 20000

  private val ConvertCommand = "openssl pkcs8 -topk8 -nocrypt -in rsa_key.pem -out rsa_key.p8"

  val Encrypted: String = s"The private key is encrypted; give an unencrypted PKCS#8 key (convert it with: $ConvertCommand)"
  val Pkcs1: String     = s"The private key is in the PKCS#1 form; give an unencrypted PKCS#8 key (convert it with: $ConvertCommand)"
  val NotRsa: String    = "The private key must be an RSA key"
  val TooShort: String  = "The RSA private key must be at least 2048 bits"
  val Malformed: String = "The private key is not an unencrypted PKCS#8 PEM key (one block that starts with BEGIN PRIVATE KEY)"

  /** Every `Left` is fixed text: it never quotes any of the input. */
  def parse(pem: String): Either[String, SnowflakePrivateKey] = {
    val text = pem.trim
    if (text.length > MaxPemChars) Left(Malformed)
    else if (text.contains("BEGIN ENCRYPTED PRIVATE KEY") || text.contains("Proc-Type: 4,ENCRYPTED")) Left(Encrypted)
    else if (text.contains("BEGIN RSA PRIVATE KEY")) Left(Pkcs1)
    else if (!oneBlock(text)) Left(Malformed)
    else
      Pkcs8Pem.privateKey(text) match {
        case Some(rsa: RSAPrivateCrtKey) =>
          if (rsa.getModulus.bitLength < MinBits) Left(TooShort) else Right(new SnowflakePrivateKey(rsa, fingerprintOf(rsa)))
        case Some(_) => Left(Malformed)
        case None    => Left(if (Pkcs8Pem.privateKey(text, "EC").isDefined) NotRsa else Malformed)
      }
  }

  private def oneBlock(text: String): Boolean =
    text.startsWith(Pkcs8Pem.Begin) && text.endsWith(Pkcs8Pem.End) && text.indexOf(Pkcs8Pem.Begin, 1) < 0

  /** Snowflake's `RSA_PUBLIC_KEY_FP`: `SHA256:` and the base64 SHA-256 of the public key's DER form. */
  private def fingerprintOf(key: RSAPrivateCrtKey): String = {
    val public = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(key.getModulus, key.getPublicExponent))
    "SHA256:" + Base64.getEncoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(public.getEncoded))
  }
}
