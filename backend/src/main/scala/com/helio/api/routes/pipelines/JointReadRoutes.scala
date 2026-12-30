package com.helio.api.routes.pipelines

import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.api.protocols.pipelines._
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.ratelimit.{AccountSlots, ReadBudget, ReadPlaces}
import org.apache.pekko.NotUsed
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{`Cache-Control`, CacheDirectives}
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.slf4j.LoggerFactory
import spray.json._

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.util.{Failure, Success}
import scala.util.control.NonFatal

/** HEL-2276 D6/D7: the times of a joint read. `maxUriLength` is what the server accepts on a request line, so a read whose
 *  single request would be refused for its length is refused here too. */
final case class JointReadSettings(
    maxUriLength: Int,
    readTimeout: FiniteDuration = 20.seconds,
    unreadAfter: FiniteDuration = 10.seconds
)

/** The limits of joint reads, one set per process (design D7). */
final case class JointReadLimits(
    requests: AccountSlots = new AccountSlots(2),
    budget: ReadBudget = new ReadBudget(),
    places: ReadPlaces = new ReadPlaces(3)
)

object JointReadRoutes {
  val MaxBodyBytes: Int = 256 * 1024

  /** The single route a read stands for. The caller supplies ids and query values only, never a path. */
  def singleRequest(read: RunRead): HttpRequest = {
    def of(segments: String*): Uri = Uri(path = segments.foldLeft(Uri.Path.Empty: Uri.Path)(_ / _))
    HttpRequest(HttpMethods.GET, read match {
      case RowsRead(id, offset, limit, sort, filter) =>
        val query = Vector("offset" -> offset.toString, "limit" -> limit.toString) ++
          sort.map("sort" -> _) ++ filter.map("filter" -> _)
        of("outputs", id, "rows").withQuery(Uri.Query(query: _*))
      case OutputMetaRead(id)      => of("outputs", id)
      case OutputHistoryRead(id)   => of("outputs", id, "history")
      case OutputInsightRead(id)   => of("outputs", id, "insight")
      case PipelineSummaryRead(id) => of("pipelines", id)
    })
  }
}

/** `POST /api/run-reads` (HEL-2276): the reads a finished run makes a page repeat, in one request. Each read is run as its
 *  single `GET` through `single`, this user's real Output and Pipeline routes, so the answer is the single route's answer:
 *  access, validation and error bodies cannot drift. The answer is one NDJSON line per read as it completes
 *  (`schemas/pipelines/run-reads-line`). The general limiter counts the request once; the reads have limits of their own. */
final class JointReadRoutes(
    user: AuthenticatedUser,
    // Built on the first read that needs it: this class is constructed for every request that passes its place in the tree.
    singleRoutes: () => HttpRequest => Future[HttpResponse],
    limits: JointReadLimits,
    settings: JointReadSettings,
    // HEL-2276 D13: what a request costs the read budget (`JointReadPrice`).
    price: Vector[RunRead] => Future[Int]
)(implicit ec: ExecutionContext, mat: Materializer)
    extends JsonProtocols {

  private val log     = LoggerFactory.getLogger(getClass)
  private val account = user.id.value
  private lazy val single = singleRoutes()

  val routes: Route =
    path("run-reads") {
      post {
        RunSharingHttp.jsonBody(JointReadRoutes.MaxBodyBytes) { json =>
          RunSharingRequests.reads(json) match {
            case Left(message) => complete(StatusCodes.BadRequest, ErrorResponse(message))
            case Right(request) =>
              limits.requests.tryAcquire(account) match {
                case None => RunSharingHttp.tooMany(1, "Too many joint reads are running at once")
                case Some(release) =>
                  // HEL-2276 D13: the request is weighed after its place is taken; every way out gives the place back.
                  onComplete(Future.delegate(price(request.reads))) {
                    case Failure(e) =>
                      release()
                      log.error("A joint request could not be weighed", e)
                      complete(StatusCodes.InternalServerError, ErrorResponse("Internal server error"))
                    case Success(cost) => charged(request.reads, cost, release)
                  }
              }
          }
        }
      }
    }

  private def charged(reads: Vector[RunRead], cost: Int, release: () => Unit): Route =
    limits.budget.tryTake(account, cost) match {
      case Left(seconds) =>
        release()
        RunSharingHttp.tooMany(seconds, "Joint read limit reached")
      case Right(()) =>
        val lines = RunSharingHttp.releasedWhenDone(answers(reads), settings.unreadAfter)(release)
        complete(HttpResponse(
          entity = HttpEntity.Chunked.fromData(DraftPreviewRoutes.NdJson, lines),
          headers = List(`Cache-Control`(CacheDirectives.`no-store`))
        ))
    }

  private def answers(reads: Vector[RunRead]): Source[ByteString, Any] =
    Source.lazySource { () =>
      val run = new Run
      Source(reads.zipWithIndex)
        .mapAsyncUnordered(limits.places.max) { case (read, index) => run.one(index, read) }
        .map { case (line, place) => place.answerSent(); line }
        .watchTermination() { (notUsed: NotUsed, done) =>
          done.onComplete(_ => run.close())
          notUsed
        }
    }

  /** One request's reads: what it still waits for and what it holds, so closing the connection gives all of it back. */
  private final class Run {
    private val closed  = new AtomicBoolean(false)
    private val waiting = ConcurrentHashMap.newKeySet[() => Unit]()
    private val held    = ConcurrentHashMap.newKeySet[ReadPlaces#Place]()

    def one(index: Int, read: RunRead): Future[(ByteString, ReadPlaces#Place)] = {
      val (asked, withdraw) = limits.places.acquire(account)
      waiting.add(withdraw)
      if (closed.get) withdraw()
      asked.flatMap { place =>
        waiting.remove(withdraw)
        held.add(place)
        // Checked after `add`: either `close` sees this place, or this sees `closed`.
        if (closed.get) {
          place.workEnded()
          place.answerSent()
          Future.failed(ReadPlaces.Withdrawn)
        } else timed(read, place).map { case (status, body) => line(index, status, body) -> place }
      }
    }

    def close(): Unit = {
      closed.set(true)
      waiting.forEach(withdraw => withdraw())
      held.forEach(_.answerSent())
    }
  }

  /** The read's answer, or `503` once it has taken `readTimeout`. The place is not given back until the work itself ends. */
  private def timed(read: RunRead, place: ReadPlaces#Place): Future[(Int, ByteString)] = {
    val answer = Promise[(Int, ByteString)]()
    val work   = Future.delegate(perform(read))
    val timer = mat.scheduleOnce(settings.readTimeout, () => {
      answer.trySuccess(refusal(StatusCodes.ServiceUnavailable, "The server did not answer this read in time"))
      ()
    })
    work.onComplete { result =>
      place.workEnded()
      timer.cancel()
      answer.tryComplete(result)
    }
    answer.future.recover { case NonFatal(e) =>
      log.error("A joint read failed", e)
      refusal(StatusCodes.InternalServerError, "Internal server error")
    }
  }

  private def perform(read: RunRead): Future[(Int, ByteString)] = {
    val request = JointReadRoutes.singleRequest(read)
    if (request.uri.toString.length > settings.maxUriLength)
      Future.successful(refusal(StatusCodes.UriTooLong, "The read's sort and filter are too long"))
    else
      single(request).flatMap { response =>
        response.entity.withoutSizeLimit().toStrict(60.seconds, Long.MaxValue)
          .map(body => response.status.intValue -> body.data)
      }
  }

  private def refusal(status: StatusCode, message: String): (Int, ByteString) =
    status.intValue -> ByteString(ErrorResponse(message).toJson.compactPrint)

  private def line(index: Int, status: Int, body: ByteString): ByteString =
    ByteString(s"""{"index":$index,"status":$status,"body":""") ++
      (if (body.isEmpty) ByteString("null") else body) ++ ByteString("}\n")
}
