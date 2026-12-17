package com.helio.domain.connectors

import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.sources.ContentSourceSupport
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.FakeRetryTiming
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.net.InetAddress
import java.nio.file.{Files, Paths}
import java.time.format.DateTimeFormatter
import java.time.{Instant, ZoneOffset}
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}
import scala.collection.concurrent.TrieMap
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.concurrent.{Await, Future}
import scala.jdk.CollectionConverters._
import scala.util.{Success, Try}

/** HEL-597: the REAL driver against a local stub that scripts a response per path and page, with injected retry timing
 *  (a recorded sleep advances a fake clock, so no test waits). The connector is a value; the egress guard is the
 *  production one with `resolveHost`/`isBlocked` injected. */
class RestRateLimitRetrySpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private sealed trait Resp
  private case object Ok                                                                       extends Resp
  private final case class Err(code: Int, body: String = "slow down", retryAfter: Option[String] = None) extends Resp

  private val fake      = new FakeRetryTiming
  private val log       = new ConcurrentLinkedQueue[String]()
  private val starts    = new ConcurrentLinkedQueue[Long]()
  private val scripts   = TrieMap.empty[String, Vector[Resp]]
  private val hits      = TrieMap.empty[String, AtomicInteger]
  private val lastPages = TrieMap.empty[String, Int]
  private val latency   = new AtomicLong(0)
  private val flipCalls = new AtomicInteger(0)

  private var binding: Http.ServerBinding = _
  private var port: Int                   = _

  private def requests: Vector[String] = log.asScala.toVector
  private def startTimes: Vector[Long] = starts.asScala.toVector

  private def reset(): Unit = {
    fake.reset(); log.clear(); starts.clear(); scripts.clear(); hits.clear(); lastPages.clear(); latency.set(0); flipCalls.set(0)
  }
  private def script(path: String, page: Int, rs: Resp*): Unit = scripts.put(s"$path#$page", rs.toVector)

  private def ids(from: Int, n: Int): String = (from until from + n).map(i => s"""{"id":$i}""").mkString("[", ",", "]")

  private def handle(req: HttpRequest): Future[HttpResponse] = {
    log.add(req.uri.toRelative.toString)
    starts.add(fake.now)
    fake.advance(latency.get)
    val path = req.uri.path.toString
    val n    = req.uri.query().get("p").fold(1)(_.toInt)
    val key  = s"$path#$n"
    val idx  = hits.getOrElseUpdate(key, new AtomicInteger(0)).getAndIncrement
    val resp = scripts.get(key).fold[Resp](Ok)(rs => rs(math.min(idx, rs.size - 1)))
    Future.successful(resp match {
      case Ok =>
        val next =
          if (n < lastPages.getOrElse(path, 1)) List(RawHeader("Link", s"""<http://localhost:$port$path?p=${n + 1}>; rel="next""""))
          else Nil
        HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, ids((n - 1) * 2 + 1, 2)), headers = next)
      case Err(code, body, ra) =>
        HttpResponse(StatusCodes.custom(code, "x"), headers = ra.map(RawHeader("Retry-After", _)).toList, entity = HttpEntity(ContentTypes.`text/plain(UTF-8)`, body))
    })
  }

  private val resolveHost: String => Try[Array[InetAddress]] = {
    case "flip.test" =>
      Success(Array(InetAddress.getByName(if (flipCalls.getAndIncrement == 0) "127.0.0.1" else "10.0.0.1")))
    case other => ContentSourceSupport.defaultResolveHost(other)
  }
  private val isBlocked: (String, InetAddress) => Boolean = (host, addr) =>
    host match {
      case "localhost" => false
      case "flip.test" => addr.getHostAddress != "127.0.0.1" // allowed on the first resolution only
      case _           => ContentSourceSupport.isBlockedAddress(addr)
    }

  private def connectorFor(id: String, host: String) = Connector(
    ConnectorId(id), UserId("u1"), "stub", DataSourceKind.RestApi, s"http://$host:$port", "{}",
    Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH
  )
  private lazy val repo: ConnectorRepository = new ConnectorRepository(null, null) {
    override def findByIdInternal(id: ConnectorId): Future[Option[Connector]] =
      Future.successful(Some(connectorFor(id.value, if (id.value == "c-flip") "flip.test" else "localhost")))
  }
  private def driverWith(budget: FiniteDuration = RestPagination.TotalTimeout) =
    new RestApiConnectorDriver(
      connectorRepoOpt = Some(repo), resolveHost = resolveHost, isBlocked = isBlocked, pagingTotalTimeout = budget, retryTiming = Some(fake.timing)
    )
  private lazy val driver = driverWith()

  private def config(
      endpoint: String,
      pagination: Option[RestPagination] = None,
      rateLimit: Option[RestRateLimit] = None,
      id: String = "c1"
  ) = RestApiConfig(
    connectorId = id, endpoint = endpoint, queryParams = QueryParams(if (pagination.isDefined) Vector("p" -> "1") else Vector.empty),
    pagination = pagination, rateLimit = rateLimit
  )

  private def run(c: RestApiConfig, d: RestApiConnectorDriver = driver): Either[String, FetchOutcome] =
    Await.result(d.fetch(c, 1000, ConnectorResolveContext.Internal), 30.seconds)
  private def idsOf(o: FetchOutcome): Vector[Int] = o.rows.map(_.asJsObject.fields("id").convertTo[Int])
  private def rl(maxRetries: Int = 3, maxWait: Int = 60, retryOn503: Boolean = false, minInterval: Int = 0) =
    Some(RestRateLimit(Some(maxRetries), Some(maxWait), Some(retryOn503), Some(minInterval)))

  override def beforeAll(): Unit = {
    binding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(handle _), 10.seconds)
    port = binding.localAddress.getPort
  }
  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    super.afterAll()
  }

  "A retried unpaged read" should {
    "wait the Retry-After plus jitter, retry once and return the recovered rows" in {
      reset(); fake.setJitter(100)
      script("/plain", 1, Err(429, "slow down", Some("2")), Ok)
      idsOf(run(config("/plain")).toOption.get) shouldBe Vector(1, 2)
      requests should have size 2
      fake.sleeps shouldBe Vector(2100L)
    }
    "honor an HTTP-date Retry-After against the wall clock" in {
      reset(); fake.setJitter(100)
      val date = DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(fake.wall + 3000).atOffset(ZoneOffset.UTC))
      script("/plain", 1, Err(429, "slow down", Some(date)), Ok)
      run(config("/plain")).isRight shouldBe true
      fake.sleeps shouldBe Vector(3100L)
    }
    "fall back to growing, jittered backoff for an absent or unparseable Retry-After" in {
      reset(); fake.setJitter(100)
      script("/plain", 1, Err(429), Err(429, "slow down", Some("soon")), Err(429), Ok)
      run(config("/plain")).isRight shouldBe true
      fake.sleeps shouldBe Vector(600L, 1100L, 2100L)
      requests should have size 4
    }
    "fail with the curated text after exactly 1 + maxRetries requests, never echoing the body" in {
      reset()
      script("/plain", 1, Err(429, "SECRET-BODY-TEXT"))
      val result = run(config("/plain"))
      result shouldBe Left("HTTP 429: still rate limited after 3 retries")
      requests should have size 4
      run(config("/plain", rateLimit = rl(maxRetries = 1))) shouldBe Left("HTTP 429: still rate limited after 1 retry")
    }
    "refuse a hostile Retry-After at once, without waiting" in {
      reset()
      script("/plain", 1, Err(429, "slow down", Some("99999999")))
      run(config("/plain")) shouldBe Left("HTTP 429: the API asked to wait 99999999 s, more than the 60 s retry wait allows")
      requests should have size 1
      fake.sleeps shouldBe empty
    }
    "retry a Retry-After equal to maxWaitSeconds whatever the jitter draw" in {
      reset(); fake.setJitter(100)
      script("/plain", 1, Err(429, "slow down", Some("60")), Ok)
      run(config("/plain")).isRight shouldBe true
      fake.sleeps shouldBe Vector(60000L)
    }
    "refuse a throttle wait that exceeds maxWaitSeconds before retrying, without sleeping" in {
      reset()
      script("/plain", 1, Err(429), Ok)
      run(config("/plain", rateLimit = rl(maxWait = 1, minInterval = 60000))) shouldBe
        Left("HTTP 429: the 60 s throttle wait before retrying is more than the 1 s retry wait allows")
      requests should have size 1
      fake.sleeps shouldBe empty
    }
    "give a non-retried status exactly today's text and a single request" in {
      reset()
      script("/plain", 1, Err(500, "boom"))
      run(config("/plain")) shouldBe Left("HTTP 500: boom")
      requests should have size 1
      reset()
      script("/plain", 1, Err(404, "gone"))
      run(config("/plain", rateLimit = rl(retryOn503 = true))) shouldBe Left("HTTP 404: gone")
      requests should have size 1
      fake.sleeps shouldBe empty
    }
    "behave exactly as before at maxRetries 0" in {
      reset()
      script("/plain", 1, Err(429, "slow down", Some("1")))
      run(config("/plain", rateLimit = rl(maxRetries = 0))) shouldBe Left("HTTP 429: slow down")
      requests should have size 1
      fake.sleeps shouldBe empty
    }
  }

  "503 handling" should {
    "be terminal by default, with today's text" in {
      reset()
      script("/plain", 1, Err(503, "down"))
      run(config("/plain")) shouldBe Left("HTTP 503: down")
      requests should have size 1
    }
    "be retried when retryOn503 is set, and fail curated when it never recovers" in {
      reset()
      script("/plain", 1, Err(503, "down"), Ok)
      run(config("/plain", rateLimit = rl(retryOn503 = true))).isRight shouldBe true
      requests should have size 2
      reset()
      script("/plain", 1, Err(503, "down"))
      run(config("/plain", rateLimit = rl(retryOn503 = true))) shouldBe Left("HTTP 503: still unavailable after 3 retries")
    }
  }

  "A retried paged read" should {
    "retry the page that was limited and return every page's rows" in {
      reset(); fake.setJitter(100); lastPages.put("/pg", 3)
      script("/pg", 2, Err(429, "slow down", Some("2")), Ok)
      idsOf(run(config("/pg", Some(RestPagination.Link()))).toOption.get) shouldBe Vector(1, 2, 3, 4, 5, 6)
      requests should have size 4
      fake.sleeps shouldBe Vector(2100L)
    }
    "not count a retry against maxRequests" in {
      reset(); fake.setJitter(0); lastPages.put("/pg", 2)
      script("/pg", 2, Err(429, "slow down", Some("1")), Ok)
      idsOf(run(config("/pg", Some(RestPagination.Link(maxRequests = Some(2))))).toOption.get) shouldBe Vector(1, 2, 3, 4)
      requests should have size 3
    }
    "name the page when its retries are exhausted" in {
      reset(); lastPages.put("/pg", 3)
      script("/pg", 2, Err(429, "SECRET-BODY-TEXT"))
      run(config("/pg", Some(RestPagination.Link()))) shouldBe Left("Page 2: HTTP 429: still rate limited after 3 retries")
    }
    "fail page 3 fast, naming the time left, when waits have used the paging budget" in {
      reset(); fake.setJitter(0); lastPages.put("/bud", 4)
      Seq(1, 2, 3).foreach(p => script("/bud", p, Err(429, "slow down", Some("50")), Ok))
      run(config("/bud", Some(RestPagination.Link()))) shouldBe
        Left("Page 3: HTTP 429: the API asked to wait 50 s, more than the 20 s left in the paging time budget")
      fake.sleeps shouldBe Vector(50000L, 50000L)
      requests should have size 5
    }
  }

  "The throttle" should {
    "space the start of every request by minIntervalMs and never delay the first" in {
      reset(); latency.set(200); lastPages.put("/th", 4)
      idsOf(run(config("/th", Some(RestPagination.Link()), rl(minInterval = 500))).toOption.get) should have size 8
      startTimes shouldBe Vector(0L, 500L, 1000L, 1500L)
      fake.sleeps shouldBe Vector(300L, 300L, 300L)
    }
    "fail with the budget text instead of waiting past the paging deadline" in {
      reset(); lastPages.put("/th", 2)
      val result = run(config("/th", Some(RestPagination.Link()), rl(minInterval = 60000)), driverWith(30.seconds))
      result shouldBe Left("Page 2: Request throttle: waiting 60 s between requests is more than the 30 s left in the paging time budget")
      requests should have size 1
      fake.sleeps shouldBe empty
    }
  }

  "The egress guard" should {
    "run again before a retry, refusing it with the guard's text and sending no request" in {
      reset()
      script("/plain", 1, Err(429, "slow down", Some("1")), Ok)
      run(config("/plain", id = "c-flip")) shouldBe Left("URL host 'flip.test' resolves to a disallowed address")
      requests should have size 1
    }
  }

  "Interactive single-request paths" should {
    "make one request and keep today's 429 text" in {
      reset()
      script("/plain", 1, Err(429, "slow down", Some("2")))
      val c = config("/plain", rateLimit = rl(maxRetries = 5, minInterval = 1000))
      Await.result(driver.fetch(c, ConnectorResolveContext.Internal), 30.seconds) shouldBe Left("HTTP 429: slow down")
      Await.result(driver.inferSchema(c, ConnectorResolveContext.Internal), 30.seconds) shouldBe Left("HTTP 429: slow down")
      Await.result(driver.testConnection(c, ConnectorResolveContext.Internal), 30.seconds) shouldBe
        Left("The server answered HTTP 429 (Too Many Requests). It is limiting requests: try again later.")
      Await.result(driver.inferSchemaForConnector(c, connectorFor("c1", "localhost"), ""), 30.seconds) shouldBe Left("HTTP 429: slow down")
      requests should have size 4
      fake.sleeps shouldBe empty
    }
  }

  "The retry code" should {
    "never block a thread with Thread.sleep" in {
      val dir = Paths.get("src/main/scala/com/helio/domain/connectors")
      val scanned = Files.list(dir).iterator().asScala.filter(_.toString.endsWith(".scala")).toVector
      scanned should not be empty
      scanned.filter(p => Files.readString(p).contains("Thread.sleep")) shouldBe empty
    }
  }
}
