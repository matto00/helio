package com.helio.services.sources

import java.net.InetAddress

/** HEL-879 cycle-3: the typed outcome of [[ContentSourceSupport.checkEgress]] — see that
 *  method's doc comment for why this exists (distinguishing "unresolvable" from "resolves to a
 *  disallowed address" for callers with different create-time vs. fetch-time dispositions,
 *  without message-substring matching). */
sealed trait EgressCheck
object EgressCheck {
  final case class Allowed(address: InetAddress) extends EgressCheck
  final case class Invalid(message: String) extends EgressCheck
  final case class Unresolvable(message: String) extends EgressCheck
  final case class Disallowed(message: String) extends EgressCheck
}
