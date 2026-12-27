package com.helio.domain.connectors

/** HEL-595 D6: every text a failed client-credentials sign-in can end with. All fixed: none carries anything of the token URL's reply, the
 *  secret or a token. `SourceReadLimits.isLimitError` knows them ([[isMessage]]), so a run shows them. */
object OAuthTokenMessages {

  val Refused: String         = "Sign-in to the API's token URL was refused: check the client ID, the client secret and how they are sent"
  val ScopeRefused: String    = "The token URL refused the requested scope"
  val GrantNotAllowed: String = "The token URL does not allow the client credentials grant for this client"
  val Unusable: String        = "The token URL sent an answer Helio could not use"
  val Unavailable: String     = "The token URL is unavailable right now; try again shortly"
  val EgressRefused: String   = "The token URL points to an address Helio does not connect to"
  val Incomplete: String      = "This connector's OAuth settings are incomplete: edit the connector"

  private val StatusPrefix = "The token URL answered HTTP "

  def status(code: Int): String = s"$StatusPrefix$code: check the token URL and the sign-in settings"

  private val Exact = Set(Refused, ScopeRefused, GrantNotAllowed, Unusable, Unavailable, EgressRefused, Incomplete)

  def isMessage(err: String): Boolean = Exact.contains(err) || err.startsWith(StatusPrefix)

  /** The one transient cause, answered 503 where the others answer 422. */
  def isUnavailable(err: String): Boolean = err == Unavailable
}
