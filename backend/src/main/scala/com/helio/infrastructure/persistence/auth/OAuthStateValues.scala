package com.helio.infrastructure.persistence.auth

import slick.jdbc.PostgresProfile.api._

import java.security.SecureRandom
import java.sql.PreparedStatement
import java.util.Base64

/** What every consent-flow state store shares (HEL-492 D3; used by HEL-2275 too): how a `state` and a PKCE verifier are made, and how a
 *  statement that carries one reaches the database. */
object OAuthStateValues {

  private val rng = new SecureRandom()

  /** A state (128-bit hex) and a verifier (256-bit base64url). */
  def issue(): IssuedGrantState = {
    val stateBytes = new Array[Byte](16)
    rng.nextBytes(stateBytes)
    val verifierBytes = new Array[Byte](32)
    rng.nextBytes(verifierBytes)
    IssuedGrantState(stateBytes.map("%02x".format(_)).mkString, Base64.getUrlEncoder.withoutPadding.encodeToString(verifierBytes))
  }

  /** The statements that carry a state, a PKCE verifier or a code run as plain JDBC on the transaction's connection: Slick's DEBUG loggers
   *  print every bound value and result row, and none of these may appear in a log line at any level. */
  def jdbc[A](sql: String)(run: PreparedStatement => A): DBIO[A] =
    SimpleDBIO { context =>
      val statement = context.connection.prepareStatement(sql)
      try run(statement) finally statement.close()
    }
}
