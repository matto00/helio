package com.helio.domain.connectors

import org.slf4j.LoggerFactory

/** The curated, value-free message of one SQL read failure, split out of [[SqlConnectorDriver]] unchanged. The raw cause is logged server-side only. */
private[connectors] object SqlFailureMessage {

  private val log = LoggerFactory.getLogger(classOf[SqlConnectorDriver.type])

  // HEL-952 task 3.1: surface the guard's own refusal message verbatim (non-sensitive — hostname/address-class only)
  // rather than the generic category message, so a caller can tell "the guard refused this" apart from any other failure.
  def apply(e: Throwable): String = e match {
    case SqlEgressRefusedException(msg) =>
      log.warn(s"SQL execution refused by egress guard: $msg")
      msg
    case SqlConfigRefusedException(msg) =>
      log.warn(s"SQL execution refused: $msg")
      msg
    case _: SqlTlsRefusedException =>
      log.warn("SQL execution refused: the server did not pass TLS verification")
      SqlTls.RefusedMessage
    case SqlQueryRefusedException(msg) =>
      log.warn(s"SQL execution refused by the read-only guard: $msg")
      msg
    case SqlReadLimitException(msg) =>
      log.warn(s"SQL read refused by a read limit: $msg")
      msg
    case SqlRowsBusyException(msg) =>
      log.warn("SQL read refused: the per-instance rows pool is full")
      msg
    case e: SqlReadDeadlineException =>
      log.warn(s"SQL read stopped at its whole-read deadline (${e.seconds} s)")
      "SQL execution failed"
    case e: SqlConnectDeadlineException =>
      // HEL-2256: the limit only; no cause, host, user or driver text.
      log.warn(s"SQL connection stopped at its deadline (${e.limit})")
      "SQL execution failed"
    case e: SqlStepLimitException =>
      log.warn(s"SQL connection stopped at its step limit (${e.limit})")
      "SQL execution failed"
    case e if SqlReadOnlyTxn.isViolation(e) =>
      log.warn("SQL execution refused by the database's read-only transaction", e)
      ReadOnlySqlGuard.ReadOnlyViolationMessage
    case e =>
      // HEL-311: keep the "SQL execution failed" category prefix (not sensitive), drop the raw JDBC/driver message tail, log the cause.
      log.error("SQL execution failed", e)
      "SQL execution failed"
  }
}
