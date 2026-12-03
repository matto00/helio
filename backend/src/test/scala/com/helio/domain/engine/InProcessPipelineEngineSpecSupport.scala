package com.helio.domain.engine

import com.helio.domain.model.{RestSource, SqlSource}
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.services.sources.ContentSourceSupport
import com.helio.domain.steps._
import com.helio.domain.model.{PipelineId, PipelineStep, PipelineStepId}
import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import spray.json._
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._

import java.net.InetAddress
import java.nio.file.Paths
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext}

/** Engine, fixtures and builders shared by the InProcessPipelineEngine specs (split out of InProcessPipelineEngineSpec). */
trait InProcessPipelineEngineSpecSupport { self: HelioRouteTest =>

  // Not `implicit` (HEL-758): ScalatestRouteTest's own `RouteTest.executor`
  // implicit would otherwise collide with this one, ambiguous-implicit at
  // every call site relying on implicit resolution. Every existing call site
  // in this file already passes `ec` explicitly (e.g. `new
  // DataSourceRepository(null)(ec)`); the engine construction below now
  // relies on RouteTest's own implicit executor instead.
  protected val ec: ExecutionContext = ExecutionContext.global
  // LocalFileSystem with absolute baseDir; LocalFileSystem.resolve passes absolute
  // paths through unchanged, so tests can write CSVs to tmp and reference by absolute path.
  protected val fileSystem = new LocalFileSystem(Paths.get("/"))
  // HEL-952 task 8.1b: admits this spec's known-safe "localhost" SQL host past the egress guard
  // (real, unmodified isBlockedAddress for every other host) — repairs the SqlSource loadRows
  // coverage below now that the engine's SqlSource branch enforces the guard.
  protected val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  // No connector — used by every existing loadRows case (static/csv/text/pdf/
  // image) plus HEL-758's own "no connector configured" RestSource guard test.
  protected val engine = new InProcessPipelineEngine(fileSystem, sqlIsBlocked = admitLocalhost)

  /** Build a typed PipelineStep from (op, configJson) by round-tripping
   *  through the codec — fixtures stay stringly-typed but the engine
   *  receives the typed ADT. */
  protected def makeStep(op: String, config: String): PipelineStep = {
    val now = Instant.now()
    val cfg = PipelineStepConfigCodec.decode(op, config).get
    val id  = PipelineStepId("step-id")
    val pid = PipelineId("pipe-id")
    cfg match {
      case c: RenameConfig    => RenameStep(id, pid, 0, c, now, now)
      case c: FilterConfig    => FilterStep(id, pid, 0, c, now, now)
      case c: JoinConfig      => JoinStep(id, pid, 0, c, now, now)
      case c: ComputeConfig   => ComputeStep(id, pid, 0, c, now, now)
      case c: GroupByConfig   => GroupByStep(id, pid, 0, c, now, now)
      case c: CastConfig      => CastStep(id, pid, 0, c, now, now)
      case c: SelectConfig    => SelectStep(id, pid, 0, c, now, now)
      case c: LimitConfig     => LimitStep(id, pid, 0, c, now, now)
      case c: SortConfig      => SortStep(id, pid, 0, c, now, now)
      case c: AggregateConfig => AggregateStep(id, pid, 0, c, now, now)
      case c: SplitTextConfig => SplitTextStep(id, pid, 0, c, now, now)
      case c: ExtractHeadingsConfig => ExtractHeadingsStep(id, pid, 0, c, now, now)
      case c: ChunkByTokenCountConfig => ChunkByTokenCountStep(id, pid, 0, c, now, now)
      case c: DateBucketConfig => DateBucketStep(id, pid, 0, c, now, now)
      case c: PivotConfig     => PivotStep(id, pid, 0, c, now, now)
      case c: WindowConfig    => WindowStep(id, pid, 0, c, now, now)
      case c: UnpivotConfig   => UnpivotStep(id, pid, 0, c, now, now)
      case c: DedupeConfig    => DedupeStep(id, pid, 0, c, now, now)
      case c: FillNullConfig  => FillNullStep(id, pid, 0, c, now, now)
      case c: StringOpsConfig => StringOpsStep(id, pid, 0, c, now, now)
      case c: UnionConfig    => UnionStep(id, pid, 0, c, now, now)
      case c: LookupConfig   => LookupStep(id, pid, 0, c, now, now)
      case c: AssertConfig   => AssertStep(id, pid, 0, c, now, now)
      case other              => throw new MatchError("Unexpected config type: " + other.getClass.getName)
    }
  }

  protected def run(rows: Seq[Map[String, Any]], steps: PipelineStep*): Seq[Map[String, Any]] =
    Await.result(engine.execute(rows, steps.toSeq, null), 5.seconds)

  val sampleRows: Seq[Map[String, Any]] = Seq(
    Map("name" -> "alice", "age" -> 30.0, "dept" -> "eng"),
    Map("name" -> "bob",   "age" -> 25.0, "dept" -> "mkt"),
    Map("name" -> "carol", "age" -> 0.0,  "dept" -> "eng")
  )

  // ── Helpers ─────────────────────────────────────────────────────────────────

  protected def buildStaticConfig(colNames: Seq[String], rows: Seq[Map[String, Any]]): JsObject = {
    val columns = colNames.map(n => JsObject("name" -> JsString(n), "type" -> JsString("string")))
    val jsRows  = rows.map { row =>
      JsArray(colNames.map(c => row.get(c).map(v => anyToJs(v)).getOrElse(JsNull)).toVector)
    }
    JsObject("columns" -> JsArray(columns.toVector), "rows" -> JsArray(jsRows.toVector))
  }

  protected def anyToJs(v: Any): JsValue = v match {
    case null       => JsNull
    case b: Boolean => JsBoolean(b)
    case i: Int     => JsNumber(i)
    case l: Long    => JsNumber(l)
    case d: Double  => JsNumber(d)
    case s: String  => JsString(s)
    case _          => JsString(v.toString)
  }
}
