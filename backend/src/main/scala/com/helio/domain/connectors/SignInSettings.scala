package com.helio.domain.connectors

import spray.json.JsObject

/** HEL-2275 D1: what the two sign-in types that call a token URL share: [[ClientCredentialsSettings]] and [[AuthorizationCodeSettings]].
 *  The address rules, the checked writes and the token request work on this. */
trait SignInSettings {
  def tokenUrl: String
  def clientId: String
  def scope: Option[String]
  def clientAuth: String

  /** The `config.authType` these settings belong to. */
  def authType: String

  /** The `config` key the block is stored under. */
  def configKey: String

  def toJson: JsObject

  /** Every user-written address of the block; the client secret is for these (and the token they buy for the base URL). */
  def addresses: Vector[String]
}
