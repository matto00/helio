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

  // HEL-2275 D7: a Connector whose owner signs in. "Its owner" keeps each text true for an editor of a shared pipeline.
  val NotSignedIn: String      = "This connector is not signed in. Its owner can sign in on the Connectors page"
  val SignInLost: String       = "This connector's sign-in was revoked or has expired. Its owner can sign in again on the Connectors page"
  val RefusedByApi: String     = "The API refused this connector's sign-in (HTTP 401). If it keeps happening, its owner can sign in again on the Connectors page"
  val ClientNotAllowed: String = "The token URL does not allow this client to sign people in: check the client's settings with the provider, or sign in again"
  val ChangedWhileRead: String = "This connector changed while it was being read; try again"
  val SignInNotConfigured: String = "OAuth sign-in reads are not configured on this server"

  private val StatusPrefix = "The token URL answered HTTP "

  def status(code: Int): String = s"$StatusPrefix$code: check the token URL and the sign-in settings"

  private val Exact = Set(Refused, ScopeRefused, GrantNotAllowed, Unusable, Unavailable, EgressRefused, Incomplete,
    NotSignedIn, SignInLost, RefusedByApi, ClientNotAllowed, ChangedWhileRead, SignInNotConfigured)

  def isMessage(err: String): Boolean = Exact.contains(err) || err.startsWith(StatusPrefix)

  /** The one transient cause, answered 503 where the others answer 422. */
  def isUnavailable(err: String): Boolean = err == Unavailable
}
