package com.helio.api.routes.pipelines

import com.helio.domain.{RenameConfig, SelectConfig}
import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRootId, PipelineStepId, UserId, WorkspaceResourceType}
import com.helio.domain.steps.LimitConfig
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.api.protocols.sources.SqlSourceConfigPayload
import com.helio.testsupport.SqlTestTls
import spray.json._
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.server.Route
import slick.jdbc.PostgresProfile.api._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.util.concurrent.{Executors, TimeUnit}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicLong}
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration._
import scala.util.{Failure, Success, Try}
import scala.util.control.NonFatal

/** HEL-2239 tasks 1.3 and 3.2 (design D9): what concurrent reads of a Sleeper-sized stored list (SYNTHETIC: 656,710 columns of 16 characters, built
 *  inside Postgres) do to the heap. A measurement, never part of the default run: gated by `HELIO_WIDE_HEAP_EVIDENCE_PATH` and
 *  `HELIO_WIDE_HEAP_SCENARIO`. One scenario per JVM, `HELIO_TEST_JVM_XMX=1536m`, the production rows pool, 256 MiB of other live data.
 *
 *  An `OutOfMemoryError` is an expected result on main: every run appends a START line first, and a run that never finishes (a fatal error kills the
 *  actor system, or nothing answers) is recorded by the shutdown hook or the timeout. A response body is consumed as a stream and discarded, as a
 *  client reads it, so the harness holds no copy of it. */
class WideSchemaHeapSpec extends PipelineApplyProposalSpecBase with WideSchemaReadFixture {

  override protected val userId = "00000000-0000-0000-0000-00000000239c"

  private val evidencePath = sys.env.get("HELIO_WIDE_HEAP_EVIDENCE_PATH")
  private val scenario     = sys.env.get("HELIO_WIDE_HEAP_SCENARIO")
  private val label        = sys.env.getOrElse("HELIO_WIDE_HEAP_LABEL", "AFTER")
  private val enabled      = evidencePath.isDefined && scenario.isDefined

  private val Columns = 656710
  private val WaitFor = 6.minutes

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  private def live(): Long = { System.gc(); val r = Runtime.getRuntime; r.totalMemory - r.freeMemory }
  private def stable(): Long = { var i = 0; while (i < 3) { System.gc(); Thread.sleep(100); i += 1 }; live() }
  private def mib(b: Long): String = f"${b / 1048576.0}%.1f"

  private val highestUsed = new AtomicLong(0L)
  private val highestLive = new AtomicLong(0L)
  private val finished    = new AtomicBoolean(false)

  private def startSamplers(): AtomicBoolean = {
    val stop = new AtomicBoolean(false)
    val rt   = Runtime.getRuntime
    def daemon(name: String)(body: => Unit): Unit = { val t = new Thread(() => while (!stop.get) body, name); t.setDaemon(true); t.start() }
    daemon("used-heap-sampler") { highestUsed.accumulateAndGet(rt.totalMemory - rt.freeMemory, math.max(_, _)); Thread.sleep(20) }
    daemon("live-heap-sampler") { val t0 = System.nanoTime; highestLive.accumulateAndGet(live(), math.max(_, _)); Thread.sleep(math.max(50L, 2 * (System.nanoTime - t0) / 1000000L)) }
    stop
  }

  private lazy val stepRepo = new PipelineStepRepository(systemDb)(system.dispatcher)

  private def seedSleeper(name: String): String = seedStoredSchemaSource(name, Columns)

  private def seedSteps(pipeline: String, root: String, steps: Vector[(String, Any)]): Unit = {
    steps.foldLeft(Option.empty[PipelineStepId]) { case (parent, (kind, config)) =>
      val step = await(stepRepo.insertInternal(PipelineId(pipeline), kind, config, enabled = true,
        parentStepId = parent, explicitRootId = if (parent.isEmpty) Some(PipelineRootId(root)) else None, actingUserId = userId))
      Some(step.id)
    }
    ()
  }

  private def pipeline(name: String, source: String, steps: Vector[(String, Any)]): String = {
    val (id, root) = seedPipelineRow(userId, name, source)
    seedSteps(id, root, steps)
    id
  }

  private val Limit: (String, Any) = "limit" -> LimitConfig(10)
  private def rename(from: String, to: String): (String, Any) = "rename" -> RenameConfig(Map(from -> to))

  private def twoSteps  = Vector(Limit, rename("sleeper_f0000001", "renamed_one"))
  private def fiveSteps = twoSteps ++ Vector(Limit, Limit, Limit)

  /** `last_source_schema` of a pipeline, built in SQL from column numbers of the seeded names; `retyped` of them have another type. */
  private def seedBaseline(pipeline: String, from: Int, to: Int, retypedUpTo: Int): Unit = {
    await(systemDb.withSystemContext(
      sqlu"""UPDATE pipelines SET last_source_schema = (SELECT jsonb_agg(jsonb_build_object('name', 'sleeper_f' || lpad(i::text, 7, '0'),
                 'type', CASE WHEN i <= $retypedUpTo THEN 'string' ELSE 'integer' END, 'nullable', false) ORDER BY i)
               FROM generate_series($from, $to) AS g(i)) WHERE id = $pipeline"""
    ))
    ()
  }

  private def authed(path: String): HttpRequest = Get(path).addHeader(sessionCookie).addHeader(csrfHeader)

  private lazy val handler = Route.toFunction(routes)(system)

  private def fetch(path: String)(implicit ec: ExecutionContext): Future[String] = send(authed(path))

  private def send(request: HttpRequest)(implicit ec: ExecutionContext): Future[String] = {
    val started = System.nanoTime
    handler(request).flatMap { response =>
      response.entity.withoutSizeLimit.dataBytes.runFold(0L)(_ + _.length).map { bytes =>
        s"status=${response.status.intValue} bytes=$bytes ms=${(System.nanoTime - started) / 1000000L}"
      }
    }
  }

  private def detail(pipelineId: String)(implicit ec: ExecutionContext): Future[String] = {
    val started = System.nanoTime
    workspaceServices().search.getResource(AuthenticatedUser(UserId(userId)), pipelineId, WorkspaceResourceType.Pipeline)
      .map(r => s"result=${r.fold(e => s"Left(${e.message.take(120)})", _ => "Right")} ms=${(System.nanoTime - started) / 1000000L}")
  }

  /** (description, the concurrent calls), seeded before the baseline heap is read. */
  private def prepare(name: String)(implicit ec: ExecutionContext): (String, Vector[() => Future[String]]) = {
    def analyzeCalls(n: Int, id: String) = Vector.fill(n)(() => fetch(s"/api/pipelines/$id/analyze"))
    name match {
      case "analyze3-2steps" => val id = pipeline("h2", seedSleeper("wide"), twoSteps); ("3 concurrent full analyzes, 2 steps (limit, rename)", analyzeCalls(3, id))
      case "analyze3-5steps" => val id = pipeline("h5", seedSleeper("wide"), fiveSteps); ("3 concurrent full analyzes, 5 steps (limit, rename, limit x3)", analyzeCalls(3, id))
      case "analyze1-2steps" => val id = pipeline("h2", seedSleeper("wide"), twoSteps); ("1 full analyze, 2 steps", analyzeCalls(1, id))
      case "analyze1-drift" =>
        val id = pipeline("hd", seedSleeper("wide"), Vector(rename("sleeper_f0000001", "renamed_one"), rename("sleeper_f0000002", "renamed_two")))
        seedBaseline(id, 1001, Columns + 1000, retypedUpTo = 2000)
        ("1 full analyze, two deriving steps, drifted baseline (1,000 added, 1,000 removed, 1,000 retyped)", analyzeCalls(1, id))
      case "analyze1-newbaseline" =>
        val id = pipeline("hn", seedSleeper("wide"), twoSteps)
        await(systemDb.withSystemContext(sqlu"""UPDATE pipelines SET last_source_schema = '[{"name":"a","type":"string"}]' WHERE id = $id"""))
        ("1 full analyze, narrow baseline before a Sleeper-sized list", analyzeCalls(1, id))
      case "context1" | "context3" =>
        val source = seedSleeper("wide")
        (1 to 5).foreach(i => pipeline(s"c$i", source, Vector(Limit, Limit)))
        val n = if (name == "context1") 1 else 3
        (s"$n concurrent context-analyzes, 5 pipelines of 2 column-keeping steps over one source", Vector.fill(n)(() => fetch("/api/pipelines/context-analyze")))
      case "assemble1" | "assemble3" =>
        val source = seedSleeper("wide")
        (1 to 5).foreach(i => pipeline(s"c$i", source, Vector(Limit, Limit)))
        pipeline("sel", source, Vector("select" -> SelectConfig((1 to 5).map(i => f"sleeper_f$i%07d").toVector)))
        val n = if (name == "assemble1") 1 else 3
        (s"$n concurrent workspace-context assemblies, 5 column-keeping pipelines and 1 selecting 5 columns", Vector.fill(n)(() => fetch("/api/workspace/context")))
      case "detail1" | "detail3" =>
        val id = pipeline("d", seedSleeper("wide"), Vector(Limit, Limit))
        val n  = if (name == "detail1") 1 else 3
        (s"$n concurrent assistant pipeline details", Vector.fill(n)(() => detail(id)))
      case "list1-3wide" | "list3-3wide" =>
        (1 to 3).foreach(i => seedSleeper(s"wide-$i"))
        val n = if (name == "list1-3wide") 1 else 3
        (s"$n concurrent sources lists, 3 Sleeper-sized sources", Vector.fill(n)(() => fetch("/api/data-sources?limit=200")))
      case "patch-preview1" | "patch-preview3" | "patch-apply1" | "patch-apply3" =>
        val source = seedSleeper("wide")
        val path   = if (name.startsWith("patch-apply")) "/api/patch-sets/apply" else "/api/patch-sets/preview"
        val body   = s"""{"edits":[{"target":{"kind":"dataSource","id":"$source"},"op":"update","patch":{"name":"renamed"}}]}"""
        val n      = if (name.endsWith("3")) 3 else 1
        (s"$n concurrent POST $path renaming one Sleeper-sized source", Vector.fill(n)(() => send(Post(path, json(body)).addHeader(sessionCookie).addHeader(csrfHeader))))
      // The rename beside a small inline SQL root, whose create claims rows for its schema read while the edit's JSON copy is held.
      case "patch-sqlroot1" =>
        val source = seedSleeper("wide")
        val config = SqlTestTls.insecure(SqlSourceConfigPayload("postgresql", "localhost", sqlPort, "postgres", "postgres", "postgres", "SELECT 'a'::text AS name, 1 AS score")).toJson.compactPrint
        val body   = s"""{"edits":[{"target":{"kind":"dataSource","id":"$source"},"op":"update","patch":{"name":"renamed"}},
          {"target":{"kind":"pipeline"},"op":"create","patch":{"name":"sql","roots":[{"type":"sql","name":"sql-root","clientId":"r0","sqlConfig":$config}],
           "steps":[{"clientId":"s1","type":"limit","config":{"count":5},"rootClientId":"r0"}],"outputs":[{"nodeClientId":"s1","name":"o","kind":"table"}]}}]}"""
        ("1 apply renaming one Sleeper-sized source beside a pipeline create over an inline SQL root", Vector(() => send(Post("/api/patch-sets/apply", json(body)).addHeader(sessionCookie).addHeader(csrfHeader))))
      // The second edit names no source, so the set is refused after the first edit's state (list and JSON copy) was built: no response body is written.
      case "patch-resolve1" =>
        val source = seedSleeper("wide")
        def rename(id: String) = s"""{"target":{"kind":"dataSource","id":"$id"},"op":"update","patch":{"name":"renamed"}}"""
        val body   = s"""{"edits":[${rename(source)},${rename("no-such-source")}]}"""
        ("1 preview refused after resolving one Sleeper-sized source", Vector(() => send(Post("/api/patch-sets/preview", json(body)).addHeader(sessionCookie).addHeader(csrfHeader))))
      case other => fail(s"unknown scenario $other")
    }
  }

  private def outcome(t: Try[String]): String = t match {
    case Success(s) => s
    case Failure(e) => s"exception=${e.getClass.getName}: ${Option(e.getMessage).getOrElse("").take(200)}"
  }

  "concurrent reads of a Sleeper-sized stored list" should {
    "be measured at the HEL-2215 test heap" in {
      if (!enabled) cancel("set HELIO_WIDE_HEAP_EVIDENCE_PATH and HELIO_WIDE_HEAP_SCENARIO")
      val rt   = Runtime.getRuntime
      val name = scenario.get
      append(s"== START $label $name: synthetic Sleeper-shaped columns=$Columns maxHeap=${rt.maxMemory / 1048576} MiB cpus=${rt.availableProcessors} java=${System.getProperty("java.version")}")
      Runtime.getRuntime.addShutdownHook(new Thread(() =>
        if (!finished.get) append(s"RESULT $label $name: THE JVM EXITED BEFORE THE SCENARIO FINISHED (a fatal error); highest used heap seen ${highestUsed.get / 1048576} MiB")))
      Thread.setDefaultUncaughtExceptionHandler((t, e) => append(s"UNCAUGHT in ${t.getName}: ${e.getClass.getName}: ${Option(e.getMessage).getOrElse("")}"))

      val pool = Executors.newFixedThreadPool(4)
      implicit val ec: ExecutionContext = ExecutionContext.fromExecutor(pool)
      // A seeding mistake is a harness error, not a measurement: said so, and not left to the shutdown hook's wording.
      val (description, calls) = try prepare(name) catch {
        case NonFatal(e) =>
          finished.set(true)
          append(s"HARNESS ERROR $label $name: ${e.getClass.getName}: ${Option(e.getMessage).getOrElse("").take(300)}")
          throw e
      }
      val other  = Array.fill(256)(new Array[Byte](1 << 20))
      val before = stable()
      val stop   = startSamplers()
      val running = calls.map(call => Future.unit.flatMap(_ => call()).transform(t => Success(outcome(t))))
      val results = Try(Await.result(Future.sequence(running), WaitFor))
      stop.set(true)
      val lines = results match {
        case Success(all) => all.zipWithIndex.map { case (r, i) => s"  request ${i + 1}: $r" }
        case Failure(e) =>
          running.zipWithIndex.map { case (f, i) => s"  request ${i + 1}: ${f.value.map(outcome).getOrElse(s"NO ANSWER within $WaitFor")}" } :+ s"  wait ended with ${e.getClass.getName}"
      }
      append(s"RESULT $label $name: $description\n${lines.mkString("\n")}\n  peak live above baseline ${mib(highestLive.get - before)} MiB (baseline ${mib(before)} MiB); " +
        s"highest used heap seen ${highestUsed.get / 1048576} MiB of ${rt.maxMemory / 1048576} (other live data ${other.length} MiB)")
      finished.set(true)
      pool.shutdown()
      pool.awaitTermination(1, TimeUnit.SECONDS)
      // The pass condition of the fixed code (design D9): every call answered, and none with a server error other than the pool's busy refusal.
      // (The resolve-only probe is refused by design, with a 404.)
      val answered = Seq("status=200", "status=503", "result=Right") ++ Option.when(name == "patch-resolve1")("status=404")
      withClue(lines.mkString("\n")) { lines.forall(l => answered.exists(l.contains)) shouldBe true }
    }
  }
}
