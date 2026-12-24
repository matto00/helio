package com.helio.services.sources

import org.apache.pekko.actor.{ActorSystem => ClassicSystem}
import org.apache.pekko.http.scaladsl.{ClientTransport, Http}
import org.apache.pekko.http.scaladsl.settings.{ClientConnectionSettings, ConnectionPoolSettings}
import org.apache.pekko.stream.KillSwitches
import org.apache.pekko.stream.scaladsl.{Flow, Sink, Source}
import org.apache.pekko.util.ByteString

import java.io.IOException
import java.net.InetAddress
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.control.NonFatal

/** One connection to one validated address that ONE request at a time owns, so that the request can be aborted without touching any other.
 *
 *  Its pool settings are the pinned settings of `address` with `maxConnections = 1` and a transport of its own, so Pekko gives it a pool of its
 *  own (and keeps the pool's connection retries). [[drop]] marks the lane and then aborts its kill switch: every connection it has closes at once,
 *  and no new one can be opened (a retry the pool already holds included). The refusal is decided when a connection's flow is MATERIALIZED:
 *  Pekko calls `connectTo` once per pool and materializes its flow once per connection. */
final class PinnedLane private[sources] (val address: InetAddress, base: ConnectionPoolSettings) {

  private val kill          = KillSwitches.shared("pinned-lane")
  private val lock          = new Object
  private var dropped       = false
  private var open          = 0
  private val closedPromise = Promise[Unit]()

  val settings: ConnectionPoolSettings = base.withMaxConnections(1).withTransport(transport)

  def isDropped: Boolean = lock.synchronized(dropped)

  /** Completes once the lane is dropped and every connection it opened has terminated. */
  def closed: Future[Unit] = closedPromise.future

  def drop(cause: Throwable): Unit = {
    val (first, idle) = lock.synchronized { val f = !dropped; dropped = true; (f, open == 0) }
    if (first) kill.abort(cause)
    if (idle) { closedPromise.trySuccess(()); () }
  }

  /** Counts a connection as open unless the lane is dropped, in one step, so [[closed]] can never complete while one is starting. */
  private def opening(): Boolean = lock.synchronized { if (dropped) false else { open += 1; true } }

  private def connectionEnded(): Unit = {
    val last = lock.synchronized { open -= 1; dropped && open == 0 }
    if (last) { closedPromise.trySuccess(()); () }
  }

  private def transport: ClientTransport = {
    val inner = AbortableTransport(ContentSourceSupport.pinnedTransport(address), kill)
    new ClientTransport {
      override def connectTo(host: String, port: Int, connectionSettings: ClientConnectionSettings)(implicit
          classic: ClassicSystem
      ): Flow[ByteString, ByteString, Future[Http.OutgoingConnection]] =
        Flow
          .fromMaterializer { (_, _) =>
            if (!opening()) refused
            else
              try
                inner.connectTo(host, port, connectionSettings).watchTermination() { (connected, done) =>
                  done.onComplete(_ => connectionEnded())(ExecutionContext.parasitic)
                  connected
                }
              catch { case NonFatal(e) => connectionEnded(); throw e }
          }
          .mapMaterializedValue(_.flatten)
    }
  }

  private def refused: Flow[ByteString, ByteString, Future[Http.OutgoingConnection]] = {
    val cause = new IOException("the request this connection belongs to is over")
    Flow.fromSinkAndSourceMat(Sink.cancelled[ByteString], Source.failed[ByteString](cause))((_, _) => Future.failed[Http.OutgoingConnection](cause))
  }
}
