package com.helio.services.auth

import com.helio.infrastructure.crypto.TokenHashing

import java.security.SecureRandom
import java.time.Duration
import java.util.Base64

/** HEL-1715: why an emailed link was issued. The lifetime belongs to the purpose, and a token is accepted only for its own
 *  purpose, so a password-reset link can never verify an address (nor the reverse). */
sealed trait EmailLinkPurpose {
  def dbValue: String
  def lifetime: Duration
}

object EmailLinkPurpose {
  case object VerifyEmail extends EmailLinkPurpose {
    val dbValue  = "verify_email"
    val lifetime = Duration.ofHours(24)
  }
  /** HEL-1716 adds the caller; it exists now so the cross-purpose refusal is proven. */
  case object ResetPassword extends EmailLinkPurpose {
    val dbValue  = "reset_password"
    val lifetime = Duration.ofHours(1)
  }
}

/** The raw token: 32 CSPRNG bytes, base64url without padding. Only [[hash]] is ever stored. */
object EmailLinkTokens {
  private val rng = new SecureRandom()

  def generate(): String = {
    val bytes = new Array[Byte](32)
    rng.nextBytes(bytes)
    Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)
  }

  def hash(raw: String): String = TokenHashing.sha256Hex(raw)
}
