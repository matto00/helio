package com.helio.services.pipelines

import com.helio.api.routes.pipelines.{PipelineRunNotifyBus, PipelineRunRegistry, RunStatusEvent}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Sink
import org.flywaydb.core.Flyway
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json._
import java.sql.{Connection, DriverManager}
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._
import scala.util.Try

/** Shared fixtures and DB lifecycle of [[PipelineRunServiceTerminalOrderingSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait PipelineRunServiceTerminalOrderingLockSupport extends BeforeAndAfterAll with BeforeAndAfterEach { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global
  protected implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "pipeline-run-terminal-ordering-spec")
  protected val mat: Materializer = Materializer(typedSystem.classicSystem)

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var ctx: DbContext                     = _
  protected var stepRepo: PipelineStepRepository   = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var outputRepo: OutputRepository       = _
  protected var pipelineRepo: PipelineRepository   = _
  protected var runRepo: PipelineRunRepository     = _
  protected var snapshotRepo: NodeSnapshotRepository = _

  protected val openConns = new ConcurrentLinkedQueue[Connection]()
  protected val openBuses = new ConcurrentLinkedQueue[PipelineRunNotifyBus]()
  protected val heldLocks = new ConcurrentLinkedQueue[Held]()

  /** Every lock a case took is released after it, pass or fail: a failing assertion must never leave
   *  a lock held, or the service's blocked writes (and later DDL) would wait on it forever. */
  override def afterEach(): Unit =
    try heldLocks.asScala.foreach(_.release())
    finally { heldLocks.clear(); super.afterEach() }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db             = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx            = new DbContext(db, db)
    dataSourceRepo = new DataSourceRepository(ctx)
    stepRepo       = new PipelineStepRepository(ctx)
    pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)
    runRepo        = new PipelineRunRepository(ctx)
    outputRepo     = new OutputRepository(ctx)
    snapshotRepo   = new NodeSnapshotRepository(ctx)
  }

  override def afterAll(): Unit = {
    openBuses.asScala.foreach(b => Try(b.shutdown()))
    openConns.asScala.foreach(c => Try(c.close()))
    db.close(); embeddedPostgres.close(); typedSystem.terminate()
    super.afterAll()
  }

  protected def await[T](f: Future[T], d: FiniteDuration = 20.seconds): T = Await.result(f, d)

  // ── Dedicated connections (outside the service's Hikari pool) ────────────

  protected def openConn(autoCommit: Boolean): Connection = {
    val c = DriverManager.getConnection(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
    c.setAutoCommit(autoCommit)
    openConns.add(c)
    c
  }

  protected def backendPid(c: Connection): Int = {
    val rs = c.createStatement().executeQuery("SELECT pg_backend_pid()")
    rs.next(); val p = rs.getInt(1); rs.close(); p
  }

  /** One held lock = one dedicated connection + its pid. Released by rolling the txn back. */
  protected final class Held(val label: String, val conn: Connection) {
    val pid: Int = backendPid(conn)
    private var released = false
    /** Idempotent: a no-op once released (the case body and afterEach may both call it). */
    def release(): Unit = synchronized {
      if (!released) {
        released = true
        try conn.rollback() finally conn.close()
      }
    }
  }

  protected def hold(label: String, sql: String): Held = {
    val c = openConn(autoCommit = false)
    val h = new Held(label, c)
    heldLocks.add(h)
    c.createStatement().execute(sql)
    h
  }

  /** Read-only observer connection (autocommit): plain SELECTs, which no lock held here blocks. */
  protected lazy val observer: Connection = openConn(autoCommit = true)
  protected lazy val observerPid: Int     = backendPid(observer)

  protected def scalar(sql: String): Option[String] = {
    val rs = observer.createStatement().executeQuery(sql)
    try if (rs.next()) Option(rs.getString(1)) else None
    finally rs.close()
  }

  /** Every service backend (a pid that is NOT one of this spec's dedicated connections) that is
   *  currently blocked, mapped to the pids blocking it. */
  protected def blockedServiceBackends(testPids: Set[Int]): Map[Int, Set[Int]] = {
    val rs = observer.createStatement().executeQuery(
      "SELECT pid, pg_blocking_pids(pid) FROM pg_stat_activity " +
        "WHERE datname = current_database() AND cardinality(pg_blocking_pids(pid)) > 0")
    try {
      Iterator.continually(rs).takeWhile(_.next()).map { r =>
        val blockers = r.getArray(2).getArray.asInstanceOf[Array[Integer]].map(_.intValue).toSet
        r.getInt(1) -> blockers
      }.toMap.filter { case (pid, _) => !testPids.contains(pid) }
    } finally rs.close()
  }

  /** Non-vacuity: poll (waiters attach asynchronously) until some service backend is blocked by
   *  `holder`'s connection. Never a single immediate sample. */
  protected def awaitBlockedBy(holder: Held, testPids: Set[Int]): Unit = {
    val deadline = System.nanoTime() + 15.seconds.toNanos
    var seen = false
    while (!seen && System.nanoTime() < deadline) {
      seen = blockedServiceBackends(testPids).values.exists(_.contains(holder.pid))
      if (!seen) Thread.sleep(50)
    }
    withClue(s"lock '${holder.label}' (pid ${holder.pid}) never blocked a service backend -- the case would be vacuous: ") {
      seen shouldBe true
    }
  }

  // ── Registry subscriber ──────────────────────────────────────────────────

  protected final class Subscriber(registry: PipelineRunRegistry, pipelineId: String) {
    val events = new ConcurrentLinkedQueue[RunStatusEvent]()
    // Live from subscribe(); the materialized stream is held for the whole run.
    registry.subscribe(pipelineId).runWith(Sink.foreach[RunStatusEvent](e => events.add(e)))(mat)

    def snapshot: Vector[RunStatusEvent]  = events.asScala.toVector
    def terminals: Vector[RunStatusEvent] = snapshot.filter(e => RunStatusEvent.isTerminal(e.status))

    def awaitTerminal(timeout: FiniteDuration = 15.seconds): RunStatusEvent = {
      val deadline = System.nanoTime() + timeout.toNanos
      while (terminals.isEmpty && System.nanoTime() < deadline) Thread.sleep(25)
      withClue(s"no terminal event arrived after the lock was released; events=$snapshot: ") { terminals should not be empty }
      terminals.head
    }
  }

  /** Bounded window with the lock held in which NO terminal event may arrive. */
  protected val NoEventWindowMs = 1500L

  protected def assertNoTerminalWhileBlocked(sub: Subscriber, stage: String): Unit = {
    val deadline = System.currentTimeMillis() + NoEventWindowMs
    while (sub.terminals.isEmpty && System.currentTimeMillis() < deadline) Thread.sleep(25)
    withClue(s"terminal event received while write blocked ($stage); events=${sub.snapshot}: ") {
      sub.terminals shouldBe empty
    }
  }
}
