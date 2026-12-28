package com.helio.api.routes.patchsets

import com.helio.api.JsonProtocols
import com.helio.api.protocols.sources.DataSourceResponse
import com.helio.api.routes.pipelines.{PipelineApplyProposalSpecBase, WideSchemaReadFixture}
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.engine.{FileSourceMessages, SchemaReadLimits, SourceReadLimits}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, UserId}
import com.helio.domain.steps.LimitConfig
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository.SchemaParseCounters
import com.helio.testsupport.{RecordingRowsPool, StoredColumns}
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._

/** HEL-2239 D7 (tasks 3.1, 3.4): patch-set edits of a source with a wide column list, through the real routes. The list is read once per request and charged
 *  with its JSON copy; a later edit of the same set reuses it, in either order; the states and the preview fingerprint are what they were; a set that cannot
 *  fit even alone is too wide; and every outcome gives the pool back. */
class PatchSetWideSourceSpec extends PipelineApplyProposalSpecBase with WideSchemaReadFixture with Eventually with JsonProtocols {

  override protected val userId = "00000000-0000-0000-0000-00000000239d"

  /** A list of 25,000 columns is charged about 13 MiB with its copy: one fits this pool, two do not. */
  private val pool = new RecordingRowsPool(16L * 1024L * 1024L)

  override protected def schemaUnits: SchemaUnits = pool.units()

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(100, Millis))

  private implicit val routeTimeout: RouteTestTimeout = RouteTestTimeout(60.seconds)

  private val Columns = 25000

  private lazy val repo = new DataSourceRepository(systemDb)

  private val listReads = new AtomicInteger(0)

  private var wideA     = ""
  private var wideB     = ""
  private var onA       = ""
  private var onAStep   = ""
  private var onB       = ""
  private var onBStep   = ""

  override def beforeAll(): Unit = {
    super.beforeAll()
    wideA = seed("patch-wide-a")
    wideB = seed("patch-wide-b")
    val a = seedChain(userId, "patch-pipe-a", wideA, Vector("limit" -> LimitConfig(10)))
    val b = seedChain(userId, "patch-pipe-b", wideB, Vector("limit" -> LimitConfig(10)))
    onA = a._1; onAStep = a._2.last; onB = b._1; onBStep = b._2.last
    SchemaParseCounters.projectedReadHook = (id, _) => if (id == wideA) { listReads.incrementAndGet(); () }
  }

  override def afterAll(): Unit = {
    SchemaParseCounters.projectedReadHook = (_, _) => ()
    super.afterAll()
  }

  private def seed(name: String, sourceType: String = "csv", config: String = """{"path":"w.csv"}""", columns: Int = Columns): String = {
    val id = UUID.randomUUID().toString
    await(systemDb.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
             VALUES ($id, $name, $sourceType, $config::jsonb, $userId::uuid, now(), now(),
                     (SELECT jsonb_agg(jsonb_build_object('name', 'sleeper_f' || lpad(i::text, 7, '0'), 'type', 'integer') ORDER BY i)
                        FROM generate_series(1, $columns) AS g(i)))"""
    ))
    id
  }

  private def rename(id: String, name: String, fingerprint: Option[String] = None): String = {
    val print = fingerprint.fold("")(f => s""","fingerprint":"$f"""")
    s"""{"target":{"kind":"dataSource","id":"$id"$print},"op":"update","patch":{"name":"$name"}}"""
  }

  private def output(pipeline: String, step: String, name: String): String =
    s"""{"target":{"kind":"output","parentId":"$pipeline"},"op":"create","patch":{"name":"$name","kind":"table","nodeStepId":"$step"}}"""

  private def pipelineOver(source: String, name: String): String =
    s"""{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"$name","roots":[{"sourceId":"$source","clientId":"r0"}],
        "steps":[{"clientId":"s1","type":"limit","config":{"count":5},"rootClientId":"r0"}],"outputs":[{"nodeClientId":"s1","name":"o","kind":"table"}]}}"""

  private def set(edits: String*): String = edits.mkString("""{"edits":[""", ",", "]}")

  private def post(path: String, body: String): HttpRequest = Post(path, json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  private def answered(request: HttpRequest): (StatusCode, String) = request ~> routes ~> check((status, responseAs[String]))

  private def preview(edits: String*): (StatusCode, String) = answered(post("/api/patch-sets/preview", set(edits: _*)))
  private def applySet(edits: String*): (StatusCode, String) = answered(post("/api/patch-sets/apply", set(edits: _*)))

  private def ok(result: (StatusCode, String)): JsObject = {
    withClue(result._2.take(400))(result._1 shouldBe StatusCodes.OK)
    result._2.parseJson.asJsObject
  }

  private def appliedCleanly(result: (StatusCode, String)): JsObject = {
    val body = ok(result)
    body.fields.get("failure").filterNot(_ == JsNull) shouldBe None
    body
  }

  private def restored(): Unit = { eventually(pool.inUse shouldBe 0L); pool.limitTo(None); pool.resetPeak() }

  private def nameOf(id: String): String = await(repo.findByIdOwned(DataSourceId(id), AuthenticatedUser(UserId(userId)))).get.name

  private def stored(id: String): JsObject = {
    val source = await(repo.findByIdOwned(DataSourceId(id), AuthenticatedUser(UserId(userId)))).get
    dataSourceResponseFormat.write(DataSourceResponse.fromDomain(source, await(StoredColumns.of(repo, DataSourceId(id))(system.dispatcher)))).asJsObject
  }

  private def editsOf(body: JsObject, key: String): Vector[JsObject] = body.fields(key).asInstanceOf[JsArray].elements.map(_.asJsObject)

  private def withoutTimestamp(state: JsValue): Map[String, JsValue] = state.asJsObject.fields - "updatedAt"

  /** The fingerprint written out on its own: every key sorted, the whole text hashed at once. */
  private def expectedFingerprint(state: JsObject): String = {
    def canonical(v: JsValue): String = v match {
      case JsObject(fields) => fields.toVector.sortBy(_._1).map { case (k, x) => JsString(k).compactPrint + ":" + canonical(x) }.mkString("{", ",", "}")
      case JsArray(items)   => items.map(canonical).mkString("[", ",", "]")
      case other            => other.compactPrint
    }
    val covered = JsObject(state.fields.view.filterKeys(Set("name", "type", "config", "tag", "inferredSchema")).toMap)
    "v1:" + MessageDigest.getInstance("SHA-256").digest(canonical(covered).getBytes(StandardCharsets.UTF_8)).map(b => f"${b & 0xff}%02x").mkString
  }

  "a rename of a wide source" should {
    "preview the same states and fingerprint, apply them, read the list once per request, and undo" in {
      val before = stored(wideA)
      listReads.set(0)
      pool.resetPeak()
      val previewed = editsOf(ok(preview(rename(wideA, "patch-wide-a2"))), "edits").head
      listReads.get shouldBe 1
      pool.peak should be >= SchemaReadLimits.heldBytes(Columns, 16L * Columns) + SchemaReadLimits.saveBytes(Columns, 16L * Columns)
      previewed.fields("before") shouldBe before
      previewed.fields("after") shouldBe JsObject(before.fields.updated("name", JsString("patch-wide-a2")))
      val fingerprint = previewed.fields("fingerprint").convertTo[String]
      fingerprint shouldBe expectedFingerprint(before)
      restored()

      listReads.set(0)
      val applied = appliedCleanly(applySet(rename(wideA, "patch-wide-a2", Some(fingerprint))))
      listReads.get shouldBe 1
      val outcome = editsOf(applied, "edits").head
      outcome.fields("priorState") shouldBe before
      withoutTimestamp(outcome.fields("resultingState")) shouldBe withoutTimestamp(stored(wideA))
      restored()

      val undone = ok(answered(post(s"/api/patch-sets/${applied.fields("applicationId").convertTo[String]}/undo", "{}")))
      val back   = editsOf(undone, "edits").head
      back.fields("status") shouldBe JsString("restored")
      withoutTimestamp(back.fields("resultingState")) shouldBe withoutTimestamp(stored(wideA))
      nameOf(wideA) shouldBe "patch-wide-a"
      restored()
    }

    "restore nothing on undo while the pool is full" in {
      val applied = appliedCleanly(applySet(rename(wideA, "patch-undo-full")))
      restored()
      pool.limitTo(Some(0L))
      val (status, body) = answered(post(s"/api/patch-sets/${applied.fields("applicationId").convertTo[String]}/undo", "{}"))
      status shouldBe StatusCodes.ServiceUnavailable
      body should include(SourceReadLimits.SourceRowsBusyMessage)
      nameOf(wideA) shouldBe "patch-undo-full"
      restored()
      appliedCleanly(applySet(rename(wideA, "patch-wide-a")))
      restored()
    }

    "be refused busy on a full pool, changing nothing" in {
      pool.limitTo(Some(0L))
      listReads.set(0)
      Seq(preview(rename(wideA, "nope")), applySet(rename(wideA, "nope"))).foreach { case (status, body) =>
        status shouldBe StatusCodes.ServiceUnavailable
        body should include(SourceReadLimits.SourceRowsBusyMessage)
      }
      listReads.get shouldBe 0
      nameOf(wideA) shouldBe "patch-wide-a"
      restored()
    }
  }

  "a set that also reads the renamed source's columns" should {
    "reuse the held list for an Output over it, in either order" in {
      Seq(
        Seq(rename(wideA, "patch-wide-a"), output(onA, onAStep, "after-rename")),
        Seq(output(onA, onAStep, "before-rename"), rename(wideA, "patch-wide-a"))
      ).foreach { edits =>
        ok(preview(edits: _*))
        restored()
        appliedCleanly(applySet(edits: _*))
        restored()
      }
    }

    "hand it to a pipeline create's dry run and create" in {
      val edits = Seq(rename(wideA, "patch-wide-a"), pipelineOver(wideA, "patch-created-pipe"))
      ok(preview(edits: _*))
      restored()
      listReads.set(0)
      appliedCleanly(applySet(edits: _*))
      listReads.get shouldBe 1
      restored()
    }

    "read the list once for two edits of the same source" in {
      listReads.set(0)
      ok(preview(rename(wideA, "patch-wide-a"), rename(wideA, "patch-wide-a")))
      listReads.get shouldBe 1
      restored()
    }

    "be too wide, not busy, for an Output over a wider source, in either order and by preview and apply alike" in {
      // Its list cannot be read beside what the rename keeps.
      val wider = seedStoredSchemaSource("patch-wider", 40000)
      val (pipeline, steps) = seedChain(userId, "patch-pipe-wider", wider, Vector("limit" -> LimitConfig(10)))
      val renamed = rename(wideA, "patch-wide-a")
      val other   = output(pipeline, steps.last, "other")
      Seq(Seq(renamed, other), Seq(other, renamed)).foreach { edits =>
        Seq(preview _, applySet _).foreach { call =>
          val (status, body) = call(edits)
          withClue(body.take(300))(status shouldBe StatusCodes.UnprocessableEntity)
          body should include(SchemaReadLimits.TooWideMessage)
          restored()
        }
      }
    }

    "be too wide for two wide renames, changing nothing" in {
      Seq(preview _, applySet _).foreach { call =>
        val (status, body) = call(Seq(rename(wideA, "nope-a"), rename(wideB, "nope-b")))
        withClue(body.take(300))(status shouldBe StatusCodes.UnprocessableEntity)
        body should include(SchemaReadLimits.TooWideMessage)
        restored()
      }
      nameOf(wideA) shouldBe "patch-wide-a"
      nameOf(wideB) shouldBe "patch-wide-b"
    }
  }

  "a rename of a source whose list alone is too wide" should {
    // 60,000 columns are charged about 33 MiB, over this pool.
    "advise what a file source's owner can do for gcs and s3, and keep the root-selector advice for REST" in {
      Seq(
        ("gcs", """{"bucket":"b","objectKey":"w.json","clientEmail":"sa@p.iam.gserviceaccount.com","credentialId":"c"}""", FileSourceMessages.TooWideMessage),
        ("s3", """{"bucket":"b","objectKey":"w.json","region":"us-east-1","credentialId":"c"}""", FileSourceMessages.TooWideMessage),
        ("rest_api", """{"connectorId":"c-x","endpoint":"/rows","queryParams":[]}""", SchemaReadLimits.TooWideMessage)
      ).foreach { case (sourceType, config, message) =>
        val id = seed(s"patch-too-wide-$sourceType", sourceType, config, columns = 60000)
        Seq(preview _, applySet _).foreach { call =>
          val (status, body) = call(Seq(rename(id, "nope")))
          withClue(s"$sourceType: ${body.take(300)}")(status shouldBe StatusCodes.UnprocessableEntity)
          body.parseJson.asJsObject.fields("message") shouldBe JsString(message)
          restored()
        }
        nameOf(id) shouldBe s"patch-too-wide-$sourceType"
      }
    }
  }

  "three Output creates on one wide pipeline" should {
    "preview and apply, each check giving its claim back" in {
      val edits = (1 to 3).map(i => output(onA, onAStep, s"three-$i"))
      ok(preview(edits: _*))
      restored()
      appliedCleanly(applySet(edits: _*))
      restored()
    }
  }
}
