package com.helio.api.protocols.auth

import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import spray.json._

/** `GET /api/account/deletion` (HEL-562): what the confirmation needs. `blocked` is absent or `"last_owner"`. */
final case class AccountDeletionStatusResponse(
    passwordRequired: Boolean,
    codeRequired: Boolean,
    recentSignInRequired: Boolean,
    recentSignIn: Boolean,
    blocked: Option[String]
)

/** `POST /api/account/deletion`: the proof. */
final case class AccountDeletionRequest(password: Option[String], code: Option[String])

trait AccountDeletionProtocol extends SprayJsonSupport with DefaultJsonProtocol {
  implicit val accountDeletionStatusResponseFormat: RootJsonFormat[AccountDeletionStatusResponse] = jsonFormat5(AccountDeletionStatusResponse.apply)
  implicit val accountDeletionRequestFormat: RootJsonFormat[AccountDeletionRequest]               = jsonFormat2(AccountDeletionRequest.apply)
}
