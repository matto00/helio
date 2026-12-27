package com.helio.testsupport

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._

import java.net.InetAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._
import scala.util.{Success, Try}

/** HEL-595: a fake token endpoint and a fake API on loopback, port 0 each. Both record what they received; both replies are scripted.
 *  No real provider is ever called. `resolveHost` maps every host to loopback, for a driver or token client that is under test. */
object FakeOAuthServers {
  final case class Seen(path: String, query: String, method: String, headers: Map[String, String], body: String) {
    def authorization: Option[String] = headers.get("authorization")
  }

  val Loopback: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))
  val Unblocked: (String, InetAddress) => Boolean = (_, _) => false

  def json(body: String, status: Int = 200, headers: List[HttpHeader] = Nil): HttpResponse =
    HttpResponse(status = StatusCodes.getForKey(status).getOrElse(StatusCodes.custom(status, "x")), headers = headers,
      entity = HttpEntity(ContentTypes.`application/json`, body))

  def tokenBody(token: String, expiresIn: Int = 3600): String = s"""{"access_token":"$token","token_type":"Bearer","expires_in":$expiresIn}"""
}

final class FakeOAuthServers(implicit system: ActorSystem[_]) {
  import FakeOAuthServers._
  private implicit val ec: ExecutionContext = system.executionContext

  private val tokenLog = new ConcurrentLinkedQueue[Seen]()
  private val apiLog   = new ConcurrentLinkedQueue[Seen]()
  private val issued   = new AtomicInteger(0)

  /** Reply to the `n`th token request (1-based). */
  val tokenReply = new AtomicReference[(Int, Seen) => Future[HttpResponse]]()
  val apiReply   = new AtomicReference[Seen => Future[HttpResponse]]()

  def reset(): Unit = {
    tokenLog.clear(); apiLog.clear(); issued.set(0)
    tokenReply.set((n, _) => Future.successful(json(tokenBody(s"access-token-$n"))))
    apiReply.set(_ => Future.successful(json("""[{"id":1},{"id":2}]""")))
  }
  reset()

  private def seen(req: HttpRequest): Future[Seen] =
    req.entity.toStrict(5.seconds).map { e =>
      Seen(req.uri.path.toString, req.uri.rawQueryString.getOrElse(""), req.method.value,
        req.headers.map(h => h.lowercaseName -> h.value).toMap ++ Map("content-type" -> e.contentType.toString), e.data.utf8String)
    }

  private def bind(handler: HttpRequest => Future[HttpResponse]) =
    Await.result(Http()(system.classicSystem).newServerAt("127.0.0.1", 0).bind(handler), 10.seconds)

  private val tokenBinding = bind(req => seen(req).flatMap { s => tokenLog.add(s); tokenReply.get()(issued.incrementAndGet(), s) })
  private val apiBinding   = bind(req => seen(req).flatMap { s => apiLog.add(s); apiReply.get()(s) })

  val tokenUrl: String = s"http://token.fake.test:${tokenBinding.localAddress.getPort}/oauth/token"
  val apiBase: String  = s"http://api.fake.test:${apiBinding.localAddress.getPort}"

  def tokenRequests: Vector[Seen] = tokenLog.asScala.toVector
  def apiRequests: Vector[Seen]   = apiLog.asScala.toVector

  def stop(): Unit = {
    Await.ready(tokenBinding.unbind(), 10.seconds)
    Await.ready(apiBinding.unbind(), 10.seconds)
    ()
  }
}
