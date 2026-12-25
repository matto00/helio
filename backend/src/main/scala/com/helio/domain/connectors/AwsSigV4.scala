package com.helio.domain.connectors

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.{Instant, ZoneOffset}
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HEL-568 D4: AWS Signature Version 4 for header-signed requests, as a pure function (no clock, no logging, no I/O). There is no AWS SDK in this
 *  build on purpose: the SDK's credential provider chain reads the environment, shared files and the metadata endpoints, and nothing here can.
 *
 *  The caller decides what is signed: `headers` are the header values (lowercase names) and `signedHeaders` the names that go into the canonical
 *  request, in the order they are listed. `Authorization` is returned as the exact string to send; it is sent as a raw header, never through a
 *  modelled credentials type that may quote values. */
object AwsSigV4 {

  /** SHA-256 of the empty body: the payload hash of every request this connector sends (HEAD and GET have no body). */
  val EmptyPayloadHash: String = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

  private val Algorithm = "AWS4-HMAC-SHA256"
  private val DateFormat = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC)
  private val AmzDateFormat = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

  /** What a signing produces. Every field but the canonical request is derived from the secret, so `toString` shows none of it. */
  final class Signed(
      val canonicalRequest: String,
      val canonicalRequestHash: String,
      val stringToSign: String,
      val signature: String,
      val authorization: String
  ) {
    override def toString: String = "Signed(<redacted>)"
  }

  def amzDate(time: Instant): String = AmzDateFormat.format(time)

  /** `path` with each byte of every segment percent-encoded once (RFC 3986 unreserved kept) and every `/` kept as is: no normalisation, so an
   *  empty segment (`//`) survives and the encoded text is the exact request target. */
  def encodePath(path: String): String = encode(path, keepSlash = true)

  /** HEL-583: the canonical query string of `params`: names and values percent-encoded (RFC 3986 unreserved kept, `/` as `%2F`), `name=value` even
   *  for an empty value, sorted by encoded name (then value). The same text is the query on the wire. */
  def canonicalQuery(params: Seq[(String, String)]): String =
    params.map { case (n, v) => (encode(n, keepSlash = false), encode(v, keepSlash = false)) }.sorted.map { case (n, v) => s"$n=$v" }.mkString("&")

  private def encode(text: String, keepSlash: Boolean): String = {
    val out = new StringBuilder
    text.getBytes(StandardCharsets.UTF_8).foreach { b =>
      val c = b & 0xff
      if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '.' || c == '_' || c == '~' || (keepSlash && c == '/')) out.append(c.toChar)
      else out.append('%').append(f"$c%02X")
    }
    out.toString
  }

  def sign(
      method: String,
      canonicalUri: String,
      canonicalQuery: String,
      headers: Seq[(String, String)],
      signedHeaders: Seq[String],
      payloadHash: String,
      region: String,
      service: String,
      time: Instant,
      key: S3AccessKey
  ): Signed = {
    val byName           = headers.map { case (n, v) => n.toLowerCase -> v.trim }.toMap
    val canonicalHeaders = signedHeaders.map(n => s"$n:${byName.getOrElse(n, "")}\n").mkString
    val signedList       = signedHeaders.mkString(";")
    val canonical        = s"$method\n$canonicalUri\n$canonicalQuery\n$canonicalHeaders\n$signedList\n$payloadHash"
    val canonicalHash    = hex(sha256(canonical))
    val date             = DateFormat.format(time)
    val scope            = s"$date/$region/$service/aws4_request"
    val toSign           = s"$Algorithm\n${amzDate(time)}\n$scope\n$canonicalHash"
    val kDate            = hmac(("AWS4" + key.secret).getBytes(StandardCharsets.UTF_8), date)
    val signingKey       = hmac(hmac(hmac(kDate, region), service), "aws4_request")
    val signature        = hex(hmac(signingKey, toSign))
    val authorization    = s"$Algorithm Credential=${key.id}/$scope, SignedHeaders=$signedList, Signature=$signature"
    new Signed(canonical, canonicalHash, toSign, signature, authorization)
  }

  private def sha256(s: String): Array[Byte] = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))

  private def hmac(key: Array[Byte], data: String): Array[Byte] = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(new SecretKeySpec(key, "HmacSHA256"))
    mac.doFinal(data.getBytes(StandardCharsets.UTF_8))
  }

  private def hex(bytes: Array[Byte]): String = bytes.map(b => f"${b & 0xff}%02x").mkString
}
