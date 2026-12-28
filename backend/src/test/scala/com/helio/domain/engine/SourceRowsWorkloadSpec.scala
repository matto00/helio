package com.helio.domain.engine

import com.helio.domain.connectors.{ClaimBudget, DelayingTcpProxy, RestApiConnectorDriver, RestPagination, SqlReadMeasure, SqlReadShapes, WeightedReadPool}
import com.helio.domain.engine.SourceRowsShapes._
import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.testkit.{TempDirectorySupport, VerifiedEmbeddedPostgres}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Failure, Success, Try}

/** HEL-1987 evaluation-1 item 1 / design D6: realistic concurrent workloads END TO END through `InProcessExecutionBackend.execute` (real embedded
 *  PostgreSQL SQL roots, a real `RestApiConnectorDriver` against a local paged Sleeper-shaped stub, real CSV and dataset loads) on the real 352 MB
 *  rows pool. At most 4 reads at once. Gated by `HELIO_ROWS_HEAP_EVIDENCE_PATH` + `HELIO_ROWS_HEAP_SCENARIO` in c-fast, c-slow, d, f, g; reps by
 *  `HELIO_ROWS_HEAP_REPS` (default 5). Records outcome, wait and the pool peak of each repetition. */
class SourceRowsWorkloadSpec extends AnyWordSpec with Matchers with TempDirectorySupport with BeforeAndAfterAll {

  private val evidencePath = sys.env.get("HELIO_ROWS_HEAP_EVIDENCE_PATH")
  private val scenario     = sys.env.get("HELIO_ROWS_HEAP_SCENARIO")
  private val reps         = sys.env.get("HELIO_ROWS_HEAP_REPS").map(_.toInt).getOrElse(5)
  private val enabled      = evidencePath.isDefined && scenario.isDefined

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres = _
  private var system: ActorSystem[Nothing] = _
  private var port = 0
  private val pageDelayMs = new AtomicLong(0L)

  override def beforeAll(): Unit = if (enabled) {
    pg     = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
    system = ActorSystem[Nothing](Behaviors.empty[Nothing], "rows-workload")
    val binding = Await.result(Http(system.classicSystem).newServerAt("localhost", 0).bind { req =>
      val page = req.uri.query().get("page").fold(1)(_.toInt)
      Future {
        if (pageDelayMs.get > 0) Thread.sleep(pageDelayMs.get)
        val body = if (page <= 5) (0 until 1000).map(i => sleeperRow((page - 1) * 1000 + i, 1300)).mkString("[", ",", "]") else "[]"
        HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, body))
      }
    }, 10.seconds)
    port = binding.localAddress.getPort
  }
  override def afterAll(): Unit = { if (system != null) system.terminate(); if (pg != null) pg.close(); super.afterAll() }

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  private val now   = Instant.now()
  private val owner = UserId("00000000-0000-0000-0000-000000000001")
  private val pipeline = Pipeline(PipelineId("p"), "pipe", None, None, now, now, owner)

  private val noStepRepo: PipelineStepRepository = new PipelineStepRepository(null) {
    override def rootIdsOf(pipelineId: PipelineId): Future[Map[PipelineStepId, PipelineRootId]] = Future.successful(Map.empty)
  }

  private def sqlSource(name: String, shape: SqlReadShapes.Shape): SqlSource =
    SqlSource(DataSourceId(name), name, owner, now, now, SqlReadMeasure.configFor(pg.getPort, shape.query).copy(rowCap = Some(shape.rowCap - 1)))

  private def restSource(name: String): RestSource =
    RestSource(DataSourceId(name), name, owner, now, now,
      RestApiConfig(connectorId = "owner-rows", endpoint = "/sleeper", pagination = Some(RestPagination.Page(pageParam = Some("page"))), rowCap = Some(5000)))

  private def datasetSource(name: String) = DatasetSource(DataSourceId(name), name, owner, now, now)

  private def repo: DataSourceRepository = new DataSourceRepository(null) {
    override def readDatasetRows(id: DataSourceId): Future[Option[JsObject]] = Future.successful(Some(datasetObject(500, 20, 12)))
  }

  private lazy val connectorRepo: ConnectorRepository = new ConnectorRepository(null, null) {
    private def c(id: String) = Connector(ConnectorId(id), UserId(id), "stub", "rest_api", s"http://localhost:$port", "{}", Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH)
    override def findByIdInternal(id: ConnectorId): Future[Option[Connector]] = Future.successful(Some(c(id.value)))
  }

  private def engineOver(pool: WeightedReadPool) = {
    val driver = new RestApiConnectorDriver(connectorRepoOpt = Some(connectorRepo), isBlocked = (_, _) => false)(system)
    new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), connector = driver, sqlIsBlocked = SqlReadMeasure.admitLocalhost) {
      override protected[engine] def rowsPool: WeightedReadPool = pool
    }
  }

  /** One run over `roots` as the real backend does it; `Left(msg)` is a failure (a busy refusal when the message is the curated one). */
  private def run(engine: InProcessPipelineEngine, roots: Seq[DataSource], budget: ClaimBudget = ClaimBudget.request()): Future[Either[String, Int]] = {
    val backend = new InProcessExecutionBackend(engine, noStepRepo)
    backend.execute(pipeline, roots.map(r => (r.name, r)).toVector, Vector.empty, repo, new AssertionSink, new TruncationSink(budget),
      retain = roots.map(r => RootKey(r.name): NodeKey).toSet).map(o => Right(o.rows.size): Either[String, Int]).recover { case e => Left(String.valueOf(e.getMessage)) }
  }

  private def timed[A](f: => Future[A]): Future[(A, Double)] = { val t = System.nanoTime(); f.map(a => (a, (System.nanoTime() - t) / 1e9)) }
  private def fmt(r: (Either[String, Int], Double)): String = r._1.fold(m => s"REFUSED(${m.take(40)})", n => s"ok($n)") + f" ${r._2}%.1fs"

  private def oneRep(sc: String, pool: WeightedReadPool): String = {
    val engine = engineOver(pool)
    val r2     = SqlReadShapes.R2
    val r1     = SqlReadShapes.R1
    sc match {
      case "c-slowsql" | "c-slowsql-bg" => // the FIRST large SQL root reads for about 16 s (300 ms a server-to-client turn through HEL-1963's delaying proxy)
        val slow = sqlSource("sql1", r2).copy(config = SqlReadMeasure.configFor(slowProxy.port, r2.query).copy(rowCap = Some(r2.rowCap - 1)))
        val budget = if (sc == "c-slowsql") ClaimBudget.request() else ClaimBudget.background()
        val r = Await.result(timed(run(engine, Seq(slow, sqlSource("sql2", r2), restSource("rest1"), restSource("rest2")), budget)), 120.seconds)
        s"(c, first SQL root slowed, ${if (sc == "c-slowsql") "request-bound 10 s budget" else "background 30 s budget"}) ${fmt(r)}"
      case "c-fast" | "c-slow" =>
        val r = Await.result(timed(run(engine, Seq(sqlSource("sql1", r2), sqlSource("sql2", r2), restSource("rest1"), restSource("rest2")))), 120.seconds)
        s"(c) ${fmt(r)}"
      case "d" => // a sample (a standalone SQL load, 1,000-row default cap) arrives while (c) is running
        val cF = timed(run(engine, Seq(sqlSource("sql1", r2), sqlSource("sql2", r2), restSource("rest1"), restSource("rest2"))))
        Thread.sleep(300)
        val s = timed(engine.loadRowsWithStats(sqlSource("sample", r1).copy(config = SqlReadMeasure.configFor(pg.getPort, r1.query)), repo).map(x => Right(x._1.size): Either[String, Int]).recover { case e => Left(String.valueOf(e.getMessage)) })
        s"(d) run ${fmt(Await.result(cF, 120.seconds))} | sample ${fmt(Await.result(s, 120.seconds))}"
      case "f" => // 2 CSV-rooted runs + 1 dataset-rooted run + 1 R1 SQL read (4 concurrent: the machine cap scales (f)'s 4 CSV + dataset + (b))
        val csvRoot = (n: String) => CsvSource(DataSourceId(n), n, owner, now, now, CsvSourceConfig(csvFile.toString))
        val fs = Seq(timed(run(engine, Seq(csvRoot("csv1")))), timed(run(engine, Seq(csvRoot("csv2")))), timed(run(engine, Seq(datasetSource("ds1")))),
                     timed(run(engine, Seq(sqlSource("r1", r1)))))
        "(f) " + fs.map(f => fmt(Await.result(f, 120.seconds))).mkString(" | ")
      case "g" => // a join-shaped run whose secondary is a 25,000-row SQL source, beside 3 R1 reads: the secondary is a standalone unit of the walk (loaded here as one)
        val joinSecondary = timed(engine.loadRowsWithStats(sqlSource("secondary", r2), repo).map(x => Right(x._1.size): Either[String, Int]).recover { case e => Left(String.valueOf(e.getMessage)) })
        val b = (1 to 3).map(i => timed(run(engine, Seq(sqlSource(s"b$i", r1)))))
        s"(g) secondary ${fmt(Await.result(joinSecondary, 120.seconds))} | (b) " + b.map(f => fmt(Await.result(f, 120.seconds))).mkString(" | ")
    }
  }

  private lazy val slowProxy = new DelayingTcpProxy(pg.getPort, 300) // about 54 server-to-client turns for 25,000 rows: a read of about 16 s, past the 10 s request budget, inside the 30 s SQL deadline

  private lazy val csvFile = {
    val p = newTempFile("rows-workload-", ".csv")
    Files.write(p, csvBytes(20000, 8, 12)); p
  }

  "End-to-end workloads on the real rows pool" should {
    "record each repetition (gated)" in {
      assume(enabled, "HELIO_ROWS_HEAP_EVIDENCE_PATH or HELIO_ROWS_HEAP_SCENARIO is not set")
      val sc = scenario.get
      pageDelayMs.set(if (sc == "c-slow") 1000L else 0L)
      val pool  = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, SourceReadLimits.SourceRowsFairnessMillis)
      val peak  = new AtomicLong(0L)
      @volatile var running = true
      val sampler = new Thread(() => while (running) { peak.accumulateAndGet(pool.inUse, (a, b) => math.max(a, b)); Thread.sleep(20) }, "pool-peak")
      sampler.setDaemon(true); sampler.start()
      val lines = (1 to reps).map { i => Try(oneRep(sc, pool)) match { case Success(s) => s"rep $i: $s"; case Failure(e) => s"rep $i: ERROR ${e.getClass.getSimpleName}: ${e.getMessage}" } }
      running = false
      append(f"[AFTER D4a] scenario $sc reps $reps pool 352 MB peakPoolInUse ${peak.get / Mb}%.1f MB; " + lines.mkString(" ; ") + f"; poolInUseAtEnd ${pool.inUse / Mb}%.1f MB")
    }
  }
}
