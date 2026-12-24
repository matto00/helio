package com.helio.services.sources

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{HttpEntity, HttpRequest, HttpResponse, ResponseEntity}
import org.apache.pekko.http.scaladsl.settings.ConnectionPoolSettings
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.{Sink, Source}
import org.slf4j.LoggerFactory

import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.{Failure, Success, Try}
import scala.util.control.NonFatal

/** The one sender of a caller-influenced REST or URL request: ONE deadline covers connect, TLS, response headers and body, the pool's own
 *  retries included, and when it passes the request's connection is closed (see [[PinnedLane]]). The host lookup that precedes it is bounded
 *  by [[resolve]]. */
object PinnedExchange {

  /** How long one REST or URL request may take: the sum of the two 30 s bounds a read could use before (headers, then body). */
  val RequestTimeout: FiniteDuration = 60.seconds

  /** How long past its deadline a request is waited for after the abort, before the caller is answered anyway. */
  val TeardownBound: FiniteDuration = 5.seconds

  final class DeadlinePassed extends TimeoutException("the request passed its deadline")

  /** `answer` is what the caller waits for. `ended` completes only once nothing of the request can still be receiving bytes, so capacity is
   *  released on it and never on a timer. In the ordinary case `ended` is complete before `answer` is. */
  final case class Running[A](answer: Future[A], ended: Future[Unit])

  /** How the request is put on the wire over its lane's settings. Production uses `singleRequest`; a test substitutes one to deliver a response
   *  late or an entity that ignores the abort, which a real server cannot do on demand. */
  type Sender = (HttpRequest, ConnectionPoolSettings) => Future[HttpResponse]

  private val log = LoggerFactory.getLogger(getClass)

  /** The egress guard of `url`, on the blocking-IO dispatcher and waited for at most `within` ([[DeadlinePassed]] then). A lookup cannot be
   *  aborted: a late answer is dropped, so no connection is ever opened for it. */
  def resolve(
      url: String,
      resolveHost: String => Try[Array[InetAddress]],
      isBlocked: (String, InetAddress) => Boolean,
      within: FiniteDuration
  )(implicit system: ActorSystem[_]): Future[Either[String, InetAddress]] = {
    val classic  = system.classicSystem
    val blocking = classic.dispatchers.lookup("pekko.actor.default-blocking-io-dispatcher")
    val result   = Promise[Either[String, InetAddress]]()
    val timer    = classic.scheduler.scheduleOnce(within) { result.tryFailure(new DeadlinePassed); () }(system.executionContext)
    Future(ContentSourceSupport.validateAndResolve(url, resolveHost, isBlocked))(blocking).onComplete { outcome =>
      timer.cancel()
      result.tryComplete(outcome)
    }(ExecutionContext.parasitic)
    result.future
  }

  /** Sends `request` to the validated `address` and answers with `read`'s result. `read` must read the entity to its end or cancel it; only a
   *  connection whose body was read to its end serves another request. After the deadline `answer` fails with [[DeadlinePassed]]. */
  def apply[A](
      request: HttpRequest,
      address: InetAddress,
      timeout: FiniteDuration,
      teardownBound: FiniteDuration = TeardownBound,
      sender: Option[Sender] = None
  )(read: HttpResponse => Future[A])(implicit system: ActorSystem[_]): Running[A] = {
    implicit val ec: ExecutionContext = system.executionContext
    implicit val mat: Materializer    = Materializer(system)

    val registry = PinnedPoolSettingsCache(system.classicSystem)
    val lane     = registry.checkOut(address)
    val answer   = Promise[A]()
    val ended    = Promise[Unit]()

    val lock    = new Object
    var reading = false // the headers arrived before the deadline, so `read` decides when the request has ended
    var expired = false
    var done    = false

    // Lazy so `end` can cancel them; both are started below, before the request is sent.
    lazy val deadline = system.classicSystem.scheduler.scheduleOnce(timeout)(abort())
    lazy val lastResort = system.classicSystem.scheduler.scheduleOnce(timeout + teardownBound) {
      if (answer.tryFailure(new DeadlinePassed)) log.error("A request did not end after its deadline; its capacity stays held until it does")
    }

    def abort(): Unit = {
      val (abortNow, inRead) = lock.synchronized { if (done) (false, reading) else { expired = true; (true, reading) } }
      if (abortNow) {
        val cause = new DeadlinePassed
        lane.drop(cause)
        if (!inRead) lane.closed.onComplete(_ => end(Failure(cause), reusable = false))(ExecutionContext.parasitic)
      }
    }

    // `done` is set before the lane is given back: a deadline firing late must not drop a lane another request now owns.
    def end(outcome: Try[A], reusable: Boolean): Unit = {
      val (first, late) = lock.synchronized { val f = !done; done = true; (f, expired) }
      if (first) {
        if (!late && reusable) registry.giveBack(lane) else lane.drop(new IOException("the connection is not reusable"))
        deadline.cancel()
        lastResort.cancel()
        ended.trySuccess(())
        answer.tryComplete(if (late) Failure(new DeadlinePassed) else outcome)
        ()
      }
    }

    def failedBeforeHeaders(cause: Throwable): Unit =
      if (!lock.synchronized(expired)) {
        lane.drop(cause)
        lane.closed.onComplete(_ => end(Failure(cause), reusable = false))(ExecutionContext.parasitic)
      }

    def onResponse(response: HttpResponse): Unit =
      if (lock.synchronized { if (expired) false else { reading = true; true } }) {
        val consumed = new AtomicBoolean(response.entity.isStrict)
        val result =
          try read(response.withEntity(watched(response.entity, consumed)))
          catch { case NonFatal(e) => Future.failed(e) }
        result.onComplete(outcome => end(outcome, reusable = outcome.isSuccess && consumed.get))
      } else {
        // It turned up after the deadline: the lane is already aborted, so only the entity is let go.
        response.entity.dataBytes.runWith(Sink.cancelled)
        ()
      }

    deadline
    lastResort
    val send: Sender = sender.getOrElse((r, settings) => Http(system.classicSystem).singleRequest(r, settings = settings))
    Future
      .fromTry(Try(send(request, lane.settings)))
      .flatten
      .onComplete {
        case Success(response) => onResponse(response)
        case Failure(cause)    => failedBeforeHeaders(cause)
      }

    Running(answer.future, ended.future)
  }

  /** `entity`, setting `consumed` when its bytes have been read to the end (never on a cancel or a failure). */
  private def watched(entity: ResponseEntity, consumed: AtomicBoolean): ResponseEntity = {
    def mark[T](source: Source[T, Any]): Source[T, Any] =
      source.map(Option(_)).concat(Source.single(Option.empty[T])).mapConcat {
        case Some(element) => element :: Nil
        case None          => consumed.set(true); Nil
      }
    entity match {
      case e: HttpEntity.Default        => e.copy(data = mark(e.data))
      case e: HttpEntity.Chunked        => e.copy(chunks = mark(e.chunks))
      case e: HttpEntity.CloseDelimited => e.copy(data = mark(e.data))
      case strict                       => strict
    }
  }
}
