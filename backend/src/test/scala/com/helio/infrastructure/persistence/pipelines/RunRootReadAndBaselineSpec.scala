package com.helio.infrastructure.persistence.pipelines

import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.helio.domain.engine.{PipelineAnalyzeService, SchemaInferenceEngine}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.services.sources.SchemaInferenceFacade
import org.slf4j.LoggerFactory
import scala.jdk.CollectionConverters._
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.StoredColumns
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths}
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Try

/** HEL-2215 D8: a run reads its root without the stored column list, and the drift baseline is copied (and normalised) in SQL. The baseline must hold
 *  the same bytes as the path it replaces (read the owner-visible source, parse with `schemaFieldJsonFormat`, `compactPrint`, write), or be left
 *  alone where that path left it alone; a stored column that does not parse must still fail the run's root read. */
class RunRootReadAndBaselineSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private var pg: EmbeddedPostgres         = _
  private var db: JdbcBackend.Database     = _
  private var dsRepo: DataSourceRepository = _
  private var pipelineRepo: PipelineRepository = _

  private val ownerId = UserId(UUID.randomUUID().toString)
  private val owner   = AuthenticatedUser(ownerId)
  private val otherId = UserId(UUID.randomUUID().toString)

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db           = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    val ctx      = new DbContext(db, db)
    dsRepo       = new DataSourceRepository(ctx)
    pipelineRepo = new PipelineRepository(ctx, dsRepo)
    import PostgresProfile.api._
    Seq(ownerId, otherId).foreach { u =>
      await(db.run(sqlu"INSERT INTO users (id, email, created_at) VALUES (${u.value}::uuid, ${s"${u.value}@test.local"}, now()) ON CONFLICT DO NOTHING"))
    }
  }

  override def afterAll(): Unit = { db.close(); pg.close() }

  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  private def seedSource(schemaJson: String, owner: UserId = ownerId): String = {
    import PostgresProfile.api._
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, inferred_schema, created_at, updated_at)
                        VALUES ($id, 'ds', 'rest_api', '{"connectorId":"c","endpoint":"/e"}', ${owner.value}::uuid, $schemaJson::jsonb, now(), now())"""))
    id
  }

  private def seedPipeline(): String = {
    import PostgresProfile.api._
    val pid = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO pipelines (id, name, owner_id, last_source_schema, created_at, updated_at)
                        VALUES ($pid, 'p', ${ownerId.value}::uuid, '[{"name":"old","type":"string"}]'::jsonb, now(), now())"""))
    pid
  }

  private def stored(pid: String): String = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT coalesce(last_source_schema::text, '<null>') FROM pipelines WHERE id = $pid".as[String].head))
  }

  private def reset(pid: String): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"""UPDATE pipelines SET last_source_schema = '[{"name":"old","type":"string"}]'::jsonb WHERE id = $pid"""))
  }

  // HEL-2239 D1: the row reads carry no list, so the old path's whole read is the row read plus the column through the same mapper.
  private def fullRead(sid: String): Future[Option[DataSource]] =
    dsRepo.findByIdInternal(DataSourceId(sid)).flatMap(StoredColumns.attach(dsRepo, _))
  private def fullOwnerRead(sid: String): Future[Option[DataSource]] =
    dsRepo.findByIdOwnedByInternal(DataSourceId(sid), ownerId).flatMap(StoredColumns.attach(dsRepo, _))

  /** The path the SQL statement replaces (RunSucceededWritesChain.baselineUpsert before HEL-2215). */
  private def baselineToday(pid: String, sid: String, ownerRun: Boolean): Unit = {
    val write = fullOwnerRead(sid)
      .map(_.map(_.inferredSchema).getOrElse(Vector.empty))
      .flatMap { schema =>
        val json = schema.toJson.compactPrint
        if (ownerRun) pipelineRepo.updateLastSourceSchema(PipelineId(pid), json, owner) else pipelineRepo.updateLastSourceSchemaInternal(PipelineId(pid), json)
      }
    Try(await(write))
  }

  private val corpus: Seq[(String, Option[String])] = Seq(
    "canonical"                    -> Some("""[{"name":"a","type":"string"},{"name":"b","type":"integer","nullable":true},{"name":"c","type":"float","nullable":false}]"""),
    "every canonical value"        -> Some(DataFieldType.CanonicalWireValues.zipWithIndex.map { case (t, i) => s"""{"name":"f$i","type":"$t"}""" }.mkString("[", ",", "]")),
    "legacy synonyms"              -> Some("""[{"name":"a","type":"number"},{"name":"b","type":"double"},{"name":"c","type":"long"},{"name":"d","type":"date"}]"""),
    "unrecognised and cased types" -> Some("""[{"name":"a","type":"varchar"},{"name":"b","type":"String"},{"name":"c","type":""},{"name":"d","type":"int"},{"name":"e","type":"datetime"}]"""),
    "extra keys"                   -> Some("""[{"name":"a","type":"string","displayName":"A","x":1},{"type":"integer","name":"b"}]"""),
    "nullable not boolean"         -> Some("""[{"name":"a","type":"string","nullable":null},{"name":"b","type":"string","nullable":"true"},{"name":"c","type":"string","nullable":1}]"""),
    "empty"                        -> Some("[]"),
    "unicode and escapes"          -> Some("[{\"name\":\"\\u00fcber \\\"q\\\" \\\\ \\u2603 \\u0001\",\"type\":\"string\"}]"),
    "duplicate names"              -> Some("""[{"name":"a","type":"string"},{"name":"a","type":"integer"}]"""),
    "missing name (parse fails)"   -> Some("""[{"type":"string"}]"""),
    "type not a string (parse fails)"    -> Some("""[{"name":"a","type":5}]"""),
    "element not an object (parse fails)" -> Some("""["a"]"""),
    "not an array (parse fails)"   -> Some("""{"name":"a"}"""),
    "source missing"               -> None
  )

  "the drift baseline copied in SQL" should {
    corpus.foreach { case (label, json) =>
      Seq(true, false).foreach { ownerRun =>
        s"hold the bytes of today's path for: $label (${if (ownerRun) "owner's run" else "editor's run"})" in {
          val pid = seedPipeline()
          val sid = json.map(seedSource(_)).getOrElse(UUID.randomUUID().toString)
          baselineToday(pid, sid, ownerRun)
          val before = stored(pid)
          reset(pid)
          await(pipelineRepo.copyLastSourceSchemaBaseline(PipelineId(pid), DataSourceId(sid), ownerId, if (ownerRun) Some(owner) else None))
          stored(pid) shouldBe before
        }
      }
    }

    "write [] for a source the pipeline owner does not own, as today" in {
      val pid = seedPipeline()
      val sid = seedSource("""[{"name":"a","type":"string"}]""", otherId)
      baselineToday(pid, sid, ownerRun = true)
      val before = stored(pid)
      reset(pid)
      await(pipelineRepo.copyLastSourceSchemaBaseline(PipelineId(pid), DataSourceId(sid), ownerId, Some(owner)))
      stored(pid) shouldBe before
      before shouldBe "[]"
    }

    // Task 4.2b on the real Sleeper dictionary (env-gated: the 14.7 MB reply is not in the repo): 656,710 stored columns, today's path against the SQL copy.
    "hold the bytes of today's path for the real Sleeper schema (HELIO_SLEEPER_PATH), and the run's root read carries none of it" in {
      val path = sys.env.getOrElse("HELIO_SLEEPER_PATH", cancel("set HELIO_SLEEPER_PATH"))
      val text = new String(Files.readAllBytes(Paths.get(path)), UTF_8)
      val schema = SchemaInferenceEngine.inferSchemaFromRows(Vector(text.parseJson)).fold(e => fail(e), identity)
      val json   = SchemaInferenceFacade.toSchemaFields(schema).toJson.compactPrint
      val pid    = seedPipeline()
      val sid    = seedSource(json)
      baselineToday(pid, sid, ownerRun = true)
      val before = stored(pid)
      reset(pid)
      await(pipelineRepo.copyLastSourceSchemaBaseline(PipelineId(pid), DataSourceId(sid), ownerId, Some(owner)))
      val after = stored(pid)
      info(s"Sleeper: ${before.length} stored bytes (today's path) against ${after.length} (SQL copy), equal=${after == before}")
      after shouldBe before
      before.length should be > 30000000
      await(dsRepo.findByIdForRunInternal(DataSourceId(sid))).get.inferredSchema shouldBe empty
    }

    "map every type exactly as canonicalizeLegacy and CanonicalWireValues do" in {
      val candidates = (DataFieldType.CanonicalWireValues ++ Seq("number", "double", "long", "date", "float", "Integer", "str", "int", "datetime", "bool", "text", "")).distinct
      val pid        = seedPipeline()
      val sid        = seedSource(candidates.zipWithIndex.map { case (t, i) => JsObject("name" -> JsString(s"f$i"), "type" -> JsString(t)) }.toVector.toJson.compactPrint)
      await(pipelineRepo.copyLastSourceSchemaBaseline(PipelineId(pid), DataSourceId(sid), ownerId, Some(owner)))
      val expected = candidates.map { t =>
        val c = DataFieldType.canonicalizeLegacy(t)
        if (DataFieldType.CanonicalWireValues.contains(c)) c else "string"
      }
      stored(pid).parseJson.convertTo[Vector[SchemaField]].map(_.`type`) shouldBe expected.toVector
    }
  }

  /** The WARN lines (formatted) `PipelineAnalyzeService` logs while `body` runs. */
  private def captured(body: => Unit): Vector[String] = {
    val logger   = LoggerFactory.getLogger(PipelineAnalyzeService.getClass).asInstanceOf[LogbackLogger]
    val appender = new ListAppender[ILoggingEvent]()
    appender.start()
    logger.addAppender(appender)
    try { body; appender.list.asScala.filter(_.getLevel == Level.WARN).map(_.getFormattedMessage).toVector }
    finally logger.detachAppender(appender)
  }

  "the unknown-type WARN" should {
    Seq(
      "unrecognised and cased types" -> """[{"name":"a","type":"varchar"},{"name":"b","type":"String"},{"name":"c","type":"number"},{"name":"d","type":"int"}]""",
      "canonical only"               -> """[{"name":"a","type":"string"},{"name":"b","type":"long"}]"""
    ).foreach { case (label, json) =>
      s"be logged as many times and with the same lines when the run reads its root and captures its baseline without a parse: $label" in {
        val sid = seedSource(json)
        val pid = seedPipeline()
        // before: today's two parses of the stored column (the root read, then the baseline's owner-visible read)
        val today = captured {
          await(fullRead(sid))
          await(fullOwnerRead(sid))
        }
        // after: the projection read and the SQL copy, which return only the offending elements' name and raw type
        val after = captured {
          await(dsRepo.findByIdForRunInternal(DataSourceId(sid)))
          await(pipelineRepo.copyLastSourceSchemaBaseline(PipelineId(pid), DataSourceId(sid), ownerId, Some(owner)))
        }
        after shouldBe today
        if (label.startsWith("unrecognised")) today.size shouldBe 6 // three offenders ("number" is a legacy synonym), twice
      }
    }
  }

  "the run's root read" should {
    "carry no stored column list and every other field as a full read gives it" in {
      val sid  = seedSource("""[{"name":"a","type":"string"},{"name":"b","type":"integer"}]""")
      val full = await(fullRead(sid)).get
      val run = await(dsRepo.findByIdForRunInternal(DataSourceId(sid))).get
      run.inferredSchema shouldBe empty
      full.inferredSchema should not be empty
      (run match { case r: RestSource => r.copy(inferredSchema = Vector.empty); case other => other }) shouldBe
        (full match { case r: RestSource => r.copy(inferredSchema = Vector.empty); case other => other })
    }

    "answer None for a source that is not there" in {
      await(dsRepo.findByIdForRunInternal(DataSourceId(UUID.randomUUID().toString))) shouldBe None
    }

    Seq(
      """[{"type":"string"}]""",
      """[{"name":"a","type":5}]""",
      """["a"]""",
      """{"name":"a"}"""
    ).foreach { bad =>
      s"still fail as today for a stored column that does not parse: $bad" in {
        val sid      = seedSource(bad)
        val todayErr = Try(await(fullRead(sid))).failed.get
        val runErr   = Try(await(dsRepo.findByIdForRunInternal(DataSourceId(sid)))).failed.get
        runErr.getClass shouldBe todayErr.getClass
        runErr.getMessage shouldBe todayErr.getMessage
      }
    }
  }
}
