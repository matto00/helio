package com.helio.services.sources

import org.apache.pekko.actor.{ActorSystem => ClassicSystem}
import org.apache.pekko.http.scaladsl.{ClientTransport, Http}
import org.apache.pekko.http.scaladsl.settings.ClientConnectionSettings
import org.apache.pekko.stream.SharedKillSwitch
import org.apache.pekko.stream.scaladsl.{Flow, Keep}
import org.apache.pekko.util.ByteString

import scala.concurrent.Future

/** A transport whose connections a caller can drop: `kill` sits on both directions of the byte stream, so aborting it closes the socket whatever
 *  stage the request is in. It is below TLS, so it covers the handshake too. Abort it, never shut it down: a clean shutdown ends a close-delimited
 *  body as though it were complete. */
object AbortableTransport {

  def apply(inner: ClientTransport, kill: SharedKillSwitch): ClientTransport =
    new ClientTransport {
      override def connectTo(host: String, port: Int, settings: ClientConnectionSettings)(implicit
          classic: ClassicSystem
      ): Flow[ByteString, ByteString, Future[Http.OutgoingConnection]] =
        Flow[ByteString].via(kill.flow[ByteString]).viaMat(inner.connectTo(host, port, settings))(Keep.right).via(kill.flow[ByteString])
    }
}
