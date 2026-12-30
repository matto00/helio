package com.helio.testsupport

import java.net.InetAddress
import scala.util.Try

/** Two listeners on the SAME port, one on a wanted loopback address and a decoy on 127.0.0.1, so a spec can tell which one was reached. */
object SamePortPair {

  /** Only this pair binds this address. The port is taken on 127.0.0.1 FIRST: the kernel does not hand out a port that a 127.0.0.1 or wildcard
   *  socket holds, so it is free here too, and a second pair holds another 127.0.0.1 port. */
  val WantedAddress: String = "127.0.23.26"

  /** `(wanted, decoy)`; the caller closes both. */
  def start(): (AcceptRecordingListener, AcceptRecordingListener) = {
    val decoy = AcceptRecordingListener.start(InetAddress.getByName("127.0.0.1"), 0)
    Try(AcceptRecordingListener.start(InetAddress.getByName(WantedAddress), decoy.port))
      .fold(e => { decoy.close(); throw e }, wanted => (wanted, decoy))
  }
}
