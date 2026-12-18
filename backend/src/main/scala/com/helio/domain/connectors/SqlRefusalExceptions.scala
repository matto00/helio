package com.helio.domain.connectors

/** HEL-952: thrown by [[SqlConnectorDriver.connect]] when [[SqlConnectorDriver.checkConfigEgress]]
 *  refuses the config's host — a typed refusal (not a bare `RuntimeException`) so the task-7
 *  mutation check can assert the test fails for the RIGHT reason (this exception, not a timeout /
 *  missing driver / fixture error), and so a later ticket (HEL-953) has a typed thing to map to a
 *  4xx. `execute`/`testConnection`'s `.toEither.left.map` handlers special-case this one exception
 *  type to surface its (non-sensitive — hostname/address-class only, never a credential) refusal
 *  message verbatim rather than the generic "SQL execution failed"/"SQL connection failed"
 *  category message every OTHER connection failure still gets — this is what lets a caller (and
 *  the task-7 mutation check) tell "the guard refused this" apart from "the driver/network
 *  failed" without message-substring-matching a raw JDBC exception. */
final case class SqlEgressRefusedException(refusalMessage: String) extends RuntimeException(refusalMessage)

/** HEL-998: a SQL config this connector will not open a connection for (unsupported dialect, or a
 *  database name that could smuggle a JDBC URL parameter). Typed, like [[SqlEgressRefusedException]],
 *  so `execute`/`testConnection` surface its non-sensitive message verbatim. */
final case class SqlConfigRefusedException(refusalMessage: String) extends RuntimeException(refusalMessage)

/** HEL-547: thrown by [[SqlConnectorDriver.execute]] when [[ReadOnlySqlGuard]] refuses the stored query (before
 *  connecting in the default mode, or after connecting in the session's mode). The message is the guard's curated text. */
final case class SqlQueryRefusedException(refusalMessage: String) extends RuntimeException(refusalMessage)
