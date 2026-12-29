package com.helio.logging

import org.slf4j.bridge.SLF4JBridgeHandler

/** HEL-2309: routes `java.util.logging` through SLF4J, so records from libraries that log that way (Google's, gRPC,
  * the PostgreSQL driver) get the same encoder, severity and filters as every other line. Without it the JDK's console
  * handler writes them to stderr as plain two-line text.
  */
object JulBridge {

  /** Replaces the root `java.util.logging` handlers with the SLF4J one. Safe to call again: the previous bridge is
    * one of the handlers removed, so a record is never delivered twice.
    */
  def install(): Unit = {
    SLF4JBridgeHandler.removeHandlersForRootLogger()
    SLF4JBridgeHandler.install()
  }
}
