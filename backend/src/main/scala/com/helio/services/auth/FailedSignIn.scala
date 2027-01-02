package com.helio.services.auth

import com.helio.domain.model.UserId
import spray.json.{JsObject, JsString}

/** HEL-562 D17: what an `auth.login.failed` or `auth.lockout` row may say: a fixed reason code, and the account's id where
 *  the address belongs to one and the caller already has it. Never the typed address, nor anything derived from it (a plain
 *  hash of an address can be undone with a list of addresses). */
object FailedSignIn {
  val WrongPassword: String      = "wrong_password"
  /** The account signs in with Google only. */
  val NoPassword: String         = "no_password"
  val UnknownAddress: String     = "unknown_address"
  val WrongCode: String          = "wrong_code"
  /** The code held, but no session could be made from it. */
  val NotCompleted: String       = "not_completed"
  /** The confirmation of an account deletion, where password and code are judged together. */
  val ConfirmationFailed: String = "confirmation_failed"

  def metadata(reason: String, userId: Option[UserId] = None): JsObject =
    JsObject(Map("reason" -> JsString(reason)) ++ userId.map(id => "userId" -> JsString(id.value)))
}
