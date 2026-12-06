package com.helio.domain.connectors

import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.{BeforeAndAfterAll, Suite}

import java.net.ServerSocket
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}

/** HEL-1961: a local stub server and a real [[RestApiConnectorDriver]] over injected pools the spec can observe. The stub records what the pools
 *  hold when each request reaches it, and a path can be blocked (headers sent, body held) on a promise. A connector's owner is its id; an id
 *  starting `dead-` points at a closed port. */
trait DefaultReadStub extends BeforeAndAfterAll { this: Suite with HelioRouteTest =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected val Eight                       = 8L * 1024 * 1024
  private var binding: Http.ServerBinding = _
  protected var port: Int                 = _
  protected var closedPort: Int           = _
  @volatile protected var pools: DefaultReadPools = new DefaultReadPools()
  protected val seen    = new ConcurrentHashMap[String, String]() // path?query -> "body/parse" in use when the request arrived
  protected val blocks  = new ConcurrentHashMap[String, Promise[Unit]]()
  protected val arrived = new ConcurrentHashMap[String, Promise[Unit]]()
  protected val hits    = new AtomicInteger(0)

  protected def block(path: String): Promise[Unit]   = blocks.computeIfAbsent(path, _ => Promise[Unit]())
  protected def arrival(path: String): Promise[Unit] = arrived.computeIfAbsent(path, _ => Promise[Unit]())
  protected def reset(path: String): Unit            = { arrived.remove(path); blocks.remove(path); () }

  protected def ids(from: Int, n: Int): String = (from until from + n).map(i => s"""{"id":$i}""").mkString("[", ",", "]")
  protected def wideRows(page: Int): String =
    (0 until 2).map(i => s"""{"id":${page * 10 + i},"t":"${"w" * 20000}"}""").mkString("[", ",", "]")
  protected def json(body: String): HttpResponse = HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, body))

  /** Headers go out at once; the body is held until the path's block is completed (no Content-Length: chunked). */
  protected def chunked(path: String, body: String): HttpResponse = {
    val src = Source.single(ByteString(body.take(1))).concat(Source.future(block(path).future).map(_ => ByteString(body.drop(1))))
    HttpResponse(entity = HttpEntity.Chunked.fromData(ContentTypes.`application/json`, src))
  }

  private def pageOf(req: HttpRequest): Int = req.uri.query().get("page").fold(1)(_.toInt)

  private def handle(req: HttpRequest): Future[HttpResponse] = {
    val path = req.uri.path.toString
    hits.incrementAndGet()
    val p = pools
    seen.put(path + "?" + req.uri.rawQueryString.getOrElse(""), s"${p.body.inUse}/${p.parse.inUse}")
    arrival(path).trySuccess(())
    val page = pageOf(req)
    path match {
      case "/ok"         => Future.successful(json(ids(1, 3)))
      case "/slow"       => block(path).future.map(_ => json(ids(1, 3)))(ExecutionContext.global)
      case "/chunked"    => Future.successful(chunked(path, ids(1, 3)))
      case "/missing"    => Future.successful(HttpResponse(StatusCodes.NotFound))
      case "/dense"      => Future.successful(json((1 to 2000).map(i => s"""{"a":$i,"b":1}""").mkString("[", ",", "]")))
      case "/paged"      => Future.successful(json(if (page <= 2) ids(page * 10, 2) else "[]"))
      case "/pagedblock" => Future.successful(if (page == 1) json(ids(1, 2)) else chunked(path, ids(10, 2)))
      // a short page one (2 of 4), then the HEL-1901 probe: a chunked body held open
      case "/probe"      => Future.successful(if (page == 1) json(ids(1, 2)) else chunked(path, ids(10, 2)))
      // page two is far denser than page one, so a tiny parse pool admits page one and makes page two wait
      // HEL-1987: two wide rows (about 20,000 characters each, over the rows claim per row) a page for pages 1 and 2, then an empty page
      case "/wide"       => Future.successful(json(if (page <= 2) wideRows(page) else "[]"))
      case "/p2big"      => Future.successful(json(if (page == 1) ids(1, 3) else ids(10, 60)))
      case _             => Future.successful(HttpResponse(StatusCodes.NotFound))
    }
  }

  protected def connectorOf(id: String): Connector =
    Connector(
      ConnectorId(id), UserId(id), "stub", DataSourceKind.RestApi, s"http://localhost:${if (id.startsWith("dead-")) closedPort else port}", "{}",
      Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH
    )
  protected lazy val repo: ConnectorRepository = new ConnectorRepository(null, null) {
    override def findByIdInternal(id: ConnectorId): Future[Option[Connector]] = Future.successful(Some(connectorOf(id.value)))
    override def findByIdOwned(id: ConnectorId, user: AuthenticatedUser): Future[Option[Connector]] = Future.successful(Some(connectorOf(id.value)))
  }

  protected def driverOf(p: DefaultReadPools, gate: LargeReadGate = LargeReadGate.shared, deadline: FiniteDuration = RestPagination.TotalTimeout, clock: Option[() => Long] = None): RestApiConnectorDriver = {
    pools = p
    // `clock` replaces the paging/retry monotonic clock only (the deadline TIMER stays real): a test that must see the deadline fire while a body is
    // still being read uses a clock that runs behind, so the body-read timeout (which is the paging time left) is far later than the deadline timer.
    val timing = clock.map(c => RestRetryTiming.live(typedSystem).copy(nowMillis = c))
    new RestApiConnectorDriver(connectorRepoOpt = Some(repo), isBlocked = (_, _) => false, largeReadGate = gate, defaultReadPools = p, pagingTotalTimeout = deadline, retryTiming = timing)
  }

  protected def cfg(owner: String, endpoint: String, pagination: Option[RestPagination] = None, maxBytes: Option[Long] = None): RestApiConfig =
    RestApiConfig(connectorId = owner, endpoint = endpoint, pagination = pagination, maxResponseBytes = maxBytes)

  protected val pageOf4: Option[RestPagination] = Some(RestPagination.Page(pageParam = Some("page"), pageSizeParam = Some("size"), pageSize = Some(4)))
  protected val plainPaging: Option[RestPagination] = Some(RestPagination.Page(pageParam = Some("page")))

  protected def read(d: RestApiConnectorDriver, c: RestApiConfig, ctx: ConnectorResolveContext = ConnectorResolveContext.Internal): Future[Either[String, FetchOutcome]] =
    d.fetch(c, 1000, ctx)
  protected def await[T](f: Future[T], d: FiniteDuration = 20.seconds): T = Await.result(f, d)
  protected def eventually(cond: => Boolean, d: FiniteDuration = 5.seconds): Boolean = {
    val end = System.nanoTime() + d.toNanos
    while (!cond && System.nanoTime() < end) Thread.sleep(10)
    cond
  }

  /** Nothing is held: both pools empty, no waiter left in either, and no slot of any listed owner. */
  protected def full(p: DefaultReadPools, owners: String*): Unit = {
    if (p.body.inUse != 0L) fail(s"body pool still holds ${p.body.inUse}")
    if (p.parse.inUse != 0L) fail(s"parse pool still holds ${p.parse.inUse}")
    owners.foreach(o => if (p.slots.held(o) != 0) fail(s"slots still held for $o: ${p.slots.held(o)}"))
  }

  override def beforeAll(): Unit = {
    val s = new ServerSocket(0)
    closedPort = s.getLocalPort
    s.close()
    binding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(handle _), 10.seconds)
    port = binding.localAddress.getPort
  }
  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    super.afterAll()
  }
}
