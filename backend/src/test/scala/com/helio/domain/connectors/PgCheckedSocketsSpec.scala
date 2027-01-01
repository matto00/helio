package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.IOException
import java.lang.reflect.Modifier
import java.net.{InetAddress, ServerSocket, Socket}
import java.util.Properties
import javax.net.ssl.{SSLSocket, SSLSocketFactory}

/** HEL-2346: the sockets that carry the check: every method passed on, one stream per socket, and no TLS over an unchecked socket. */
class PgCheckedSocketsSpec extends AnyWordSpec with Matchers {

  private val loopback = InetAddress.getByName("127.0.0.1")

  private def withListener[T](body: ServerSocket => T): T = {
    val listener = new ServerSocket(0, 1, loopback)
    try body(listener)
    finally listener.close()
  }

  private def pinned(listener: ServerSocket) =
    ConnectTarget(Vector(loopback), listener.getLocalPort, _ => false, "db.seam-answers.invalid")

  private def checkedSocket(listener: ServerSocket): Socket =
    EgressConnectGuard.withTarget(pinned(listener))(new PgEgressSocketFactory(new Properties()).createSocket())

  "The TLS socket" should {
    "pass on every public method of SSLSocket and Socket" in {
      val overridable = (classOf[SSLSocket].getMethods ++ classOf[Socket].getMethods).toSeq.filter { m =>
        m.getDeclaringClass != classOf[Object] && !Modifier.isStatic(m.getModifiers) && !Modifier.isFinal(m.getModifiers)
      }
      overridable.size should be > 60
      val inherited = overridable.filter { m =>
        classOf[PgCheckedSslSocket].getMethod(m.getName, m.getParameterTypes: _*).getDeclaringClass != classOf[PgCheckedSslSocket]
      }
      inherited.map(_.getName).distinct shouldBe empty
    }
  }

  "A checked socket" should {
    "hand out the same checked input and watched output each time" in withListener { listener =>
      val socket = checkedSocket(listener)
      try {
        socket.getInputStream shouldBe a[PgAnswerStream]
        socket.getInputStream should be theSameInstanceAs socket.getInputStream
        socket.getOutputStream should be theSameInstanceAs socket.getOutputStream
      } finally socket.close()
    }

    "give the raw stream to the TLS layer once it takes over, and check what TLS hands out" in withListener { listener =>
      val socket = checkedSocket(listener)
      try {
        var seenByTls: Class[_] = null
        val layered = PgCheckedSslSocket.around(socket) {
          seenByTls = socket.getInputStream.getClass
          SSLSocketFactory.getDefault.asInstanceOf[SSLSocketFactory].createSocket(socket, "localhost", listener.getLocalPort, true)
        }
        classOf[PgAnswerStream].isAssignableFrom(seenByTls) shouldBe false
        layered shouldBe a[PgCheckedSslSocket]
      } finally socket.close()
    }
  }

  private val refusingFactories: Seq[(String, () => SSLSocketFactory)] = Seq(
    "verify"   -> (() => new SqlTlsPgSslFactory(new Properties())),
    "insecure" -> (() => new SqlTlsPgPreferFactory(new Properties()))
  )

  refusingFactories.foreach { case (mode, factory) =>
    s"The $mode TLS factory" should {
      "refuse to layer TLS over a socket that is not checked, and every other way to make a socket" in withListener { listener =>
        val plain = new Socket(loopback, listener.getLocalPort)
        try {
          intercept[IOException](factory().createSocket(plain, "localhost", listener.getLocalPort, true))
          intercept[IOException](factory().createSocket("localhost", listener.getLocalPort))
          intercept[IOException](factory().createSocket(loopback, listener.getLocalPort))
          intercept[IOException](factory().createSocket("localhost", listener.getLocalPort, loopback, 0))
          intercept[IOException](factory().createSocket(loopback, listener.getLocalPort, loopback, 0))
          ()
        } finally plain.close()
      }
    }
  }

  "The MySQL factory" should {
    "keep the unchecked socket" in {
      classOf[PgCheckedSocket].getSuperclass shouldBe classOf[EgressValidatingSocket]
      new EgressValidatingSocket() should not be a[PgCheckedSocket]
    }
  }
}
