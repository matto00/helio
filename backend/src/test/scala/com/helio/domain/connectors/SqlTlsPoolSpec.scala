package com.helio.domain.connectors

import com.helio.domain.model.SqlTlsMode
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1864 C17: the TLS mode is part of the pool fingerprint, so a pool opened under one mode is never reused under another. */
class SqlTlsPoolSpec extends AnyWordSpec with Matchers with SqlPoolSpecSupport {

  "a saved source's pool" should {

    "close the old pool when the stored tlsMode changes and not reuse its connection" in {
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server)
      val src    = source()
      val first  = value(read(src, reg))
      val second = value(read(src.copy(config = src.config.copy(tlsMode = SqlTlsMode.Insecure)), reg))
      first should not be second
      server.sessions.head.closed shouldBe true
      server.openCount shouldBe 2
      reg.closeAll()
    }
  }
}
