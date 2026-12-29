package com.helio.services.sources.signing

import org.apache.pekko.util.ByteString

import java.nio.charset.StandardCharsets.{US_ASCII, UTF_8}
import java.security.MessageDigest
import java.time.Instant
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HEL-2271: what one request claims: the bytes signed ahead of the body, and the raw digests offered for them. */
final case class PresentedSignature(signedPrefix: Array[Byte], digests: Vector[Array[Byte]])

/** Who makes a service's signing secret. */
sealed trait SecretPolicy
object SecretPolicy {
  /** Helio makes it and shows it once. */
  case object Created extends SecretPolicy
  /** The service shows it and the owner pastes it. `refusal` is fixed text: it never quotes the value. */
  final case class Pasted(accepts: String => Boolean, refusal: String) extends SecretPolicy
}

/** HEL-2271: one signing service (design D1). Both signed with HMAC-SHA256, so `matches` is shared; a later service adds one object here, one
 *  frontend entry and its id in the source schema, and nothing on the ingest path. */
trait WebhookSignatureScheme {
  /** The `service` of a source's config. */
  def id: String

  /** The signature header's name, lower case. */
  def header: String

  def secretPolicy: SecretPolicy

  /** Parses the header and checks what can be checked without the secret or the source (freshness). */
  def present(value: String, now: Instant): Option[PresentedSignature]

  /** HEL-609: the header, lower case, that carries the id of a delivery; absent when the id is in the body. */
  def idHeader: Option[String] = None

  /** A verified request that only checks the set-up and stores nothing. `header` reads a header by its lower-case name. */
  def isSetupCheck(header: String => Option[String]): Boolean = false

  /** One HMAC over the signed bytes, compared in constant time with every offered digest. Not overridden by a scheme: open so that
   *  `WebhookSignedWorkSpec` can count the calls. */
  def matches(presented: PresentedSignature, secret: Array[Byte], body: ByteString): Boolean = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(new SecretKeySpec(secret, "HmacSHA256"))
    mac.update(presented.signedPrefix)
    body.asByteBuffers.foreach(mac.update)
    val expected = mac.doFinal()
    // `map` before `exists`: every digest is compared, whichever one matches.
    presented.digests.map(MessageDigest.isEqual(_, expected)).contains(true)
  }
}

object WebhookSignatureScheme {
  private val Hex64 = "[0-9a-fA-F]{64}".r

  private[signing] def digest(hex: String): Option[Array[Byte]] =
    Option.when(Hex64.matches(hex))(hex.grouped(2).map(Integer.parseInt(_, 16).toByte).toArray)

  private[signing] def secretBytes(secret: String): Array[Byte] = secret.getBytes(UTF_8)

  private[signing] def ascii(s: String): Array[Byte] = s.getBytes(US_ASCII)
}

/** `X-Hub-Signature-256: sha256=<hex>` over the body. GitHub signs no time. */
object GitHubSignatureScheme extends WebhookSignatureScheme {
  val id     = "github"
  val header = "x-hub-signature-256"
  /** Not signed, so it recognises the sender's own redelivery only, never a replay under a new id. */
  override val idHeader: Option[String] = Some("x-github-delivery")
  val secretPolicy: SecretPolicy = SecretPolicy.Created

  private val Prefix = "sha256="

  def present(value: String, now: Instant): Option[PresentedSignature] =
    if (!value.startsWith(Prefix)) None
    else WebhookSignatureScheme.digest(value.substring(Prefix.length)).map(d => PresentedSignature(Array.emptyByteArray, Vector(d)))

  /** The event header is not signed, but turning a captured delivery into a ping only drops it. */
  override def isSetupCheck(header: String => Option[String]): Boolean = header("x-github-event").contains("ping")
}

/** `Stripe-Signature: t=<seconds>,v1=<hex>[,v1=<hex>]` over `t`, a dot and the body, keyed by the whole `whsec_` string. Only `v1` counts (`v0`
 *  is a sandbox decoy); other entries are ignored. */
object StripeSignatureScheme extends WebhookSignatureScheme {
  val id     = "stripe"
  val header = "stripe-signature"

  val ToleranceSeconds: Long = 300
  private val MaxSecretChars = 255
  private val SecretPrefix   = "whsec_"
  private val Seconds        = "[0-9]{1,12}".r

  val secretPolicy: SecretPolicy = SecretPolicy.Pasted(
    s => s.startsWith(SecretPrefix) && s.length > SecretPrefix.length && s.length <= MaxSecretChars && s.forall(c => c >= ' ' && c <= '~'),
    s"The signing secret must be the one Stripe shows for this endpoint: it starts with $SecretPrefix and is at most $MaxSecretChars characters"
  )

  def present(value: String, now: Instant): Option[PresentedSignature] = {
    val entries = value.split(",").toVector.flatMap { entry =>
      entry.split("=", 2) match {
        case Array(key, v) => Some(key.trim -> v.trim)
        case _             => None
      }
    }
    entries.collect { case ("t", t) => t } match {
      case Vector(t @ Seconds()) if math.abs(now.getEpochSecond - t.toLong) <= ToleranceSeconds =>
        val digests = entries.collect { case ("v1", hex) => WebhookSignatureScheme.digest(hex) }.flatten
        Option.when(digests.nonEmpty)(PresentedSignature(WebhookSignatureScheme.ascii(s"$t."), digests))
      case _ => None
    }
  }
}

object WebhookSignatureSchemes {
  val all: Vector[WebhookSignatureScheme] = Vector(GitHubSignatureScheme, StripeSignatureScheme)

  def byId(id: String): Option[WebhookSignatureScheme] = all.find(_.id == id)
}
