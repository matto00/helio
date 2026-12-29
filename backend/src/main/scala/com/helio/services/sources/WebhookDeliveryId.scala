package com.helio.services.sources

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest

/** HEL-609 D8: where a sender puts the id of a delivery. Only its hash is kept, and neither is ever logged. */
sealed trait SentDeliveryId

object SentDeliveryId {
  /** The lines of the sender's id header, as received. */
  final case class Header(lines: Seq[String]) extends SentDeliveryId
  /** The body's top-level string `id` (Stripe: inside the signed body). */
  case object Body extends SentDeliveryId

  /** The header of the user's own system. */
  val TokenHeader = "idempotency-key"

  val MaxChars = 255

  /** The hash over source id and id, when the sender gave exactly one usable id: 1 to [[MaxChars]] characters, a header's trimmed. */
  def hash(sourceId: String, sent: SentDeliveryId, bodyId: Option[String]): Option[Array[Byte]] = {
    val id = sent match {
      case Header(Seq(one)) => Some(one.trim)
      case Header(_)        => None
      case Body             => bodyId
    }
    id.filter(v => v.nonEmpty && v.length <= MaxChars).map { value =>
      val digest = MessageDigest.getInstance("SHA-256")
      digest.update(sourceId.getBytes(UTF_8))
      digest.update(0.toByte) // a source id holds no zero byte
      digest.digest(value.getBytes(UTF_8))
    }
  }
}
