package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, PatchDataSourceRequest}
import com.helio.domain.connectors.{FakeObject, MultiObjectHarness}
import com.helio.domain.model._
import com.helio.services.ServiceError
import org.scalatest.BeforeAndAfterAll
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2316: the owner's config edit of a saved `gcs` or `s3` source through the real service, for both vendors. */
trait ObjectSourceConfigEditBehaviours extends BeforeAndAfterAll { this: AnyWordSpec with ObjectSourceServiceFixture with MultiObjectHarness =>

  override def beforeAll(): Unit = { super.beforeAll(); startFixture() }
  override def afterAll(): Unit = { stopFixture(); super.afterAll() }

  private def rows(from: Int, to: Int, extra: Int => String = _ => ""): String =
    (from to to).map(i => s"""{"id":$i${extra(i)}}""").mkString("[", ",", "]")

  /** `late` starts in row 120, past a cap of 100. */
  private val late   = FakeObject("data.json", rows(1, 130, i => if (i >= 120) ""","late":"y"""" else ""))
  private val older  = FakeObject("p/a.csv", "id,old\n1,x\n2,x\n", written = Some("2026-01-01T00:00:00.000Z"))
  private val newer  = FakeObject("p/b.csv", "id,fresh\n3,y\n", written = Some("2026-01-05T00:00:00.000Z"))
  private val bucket = Seq(late, older, newer)

  private def serveBucket(): Unit = serve(bucket, 1000, _ => None, None)

  private def source(name: String, objectKey: String = "data.json", objectMatch: Option[String] = None, refreshMode: Option[String] = None,
      rowCap: Option[Int] = None): DataSourceId = {
    serveBucket()
    val response = create(name, objectKey, objectMatch, refreshMode, rowCap).toOption.get
    response.fetchError shouldBe None
    DataSourceId(response.source.id)
  }

  private def patch(id: DataSourceId, config: String): Either[ServiceError, CreateSourceResponse] =
    await(service.configEdit.patch(id, PatchDataSourceRequest(None, Some(config.parseJson.asJsObject)), user, unit()))

  private def edited(id: DataSourceId, config: String): CreateSourceResponse = {
    serveBucket()
    patch(id, config).fold(err => fail(s"edit of $config refused: ${err.message}"), identity)
  }

  private def stored(id: DataSourceId): DataSource = await(sources.findByIdInternal(id)).get

  private def storedConfig(id: DataSourceId): (Option[Int], String, Option[String], Option[String], Option[String], String) = stored(id) match {
    case g: GcsSource => (g.config.rowCap, g.config.objectKey, g.config.objectMatch, g.config.refreshMode, g.config.format, g.config.credentialId.value)
    case s: S3Source  => (s.config.rowCap, s.config.objectKey, s.config.objectMatch, s.config.refreshMode, s.config.format, s.config.credentialId.value)
    case other        => fail(s"unexpected source ${other.getClass.getSimpleName}")
  }

  private def runRows(id: DataSourceId) = await(engine.loadRowsWithStats(stored(id), sources))._1

  private def fields(response: CreateSourceResponse): Set[String] = response.inferredSchema.get.fields.map(_.name).toSet

  /** The content keys are sorted: a group of objects is fetched concurrently, so they arrive in either order (the rows keep name order). */
  private def requests() = (requestCount, listRequestCount, statKeys, contentKeys.sorted)

  /** What `op` asked of the bucket. `serveBucket` clears the recorded requests. */
  private def requestsOf(op: => Unit): (Int, Int, List[String], List[String]) = { serveBucket(); op; requests() }

  "a row cap edit" should {
    "keep every other setting and the key, and cap the next run" in {
      val id     = source("lower-cap")
      val before = storedConfig(id)
      val after  = edited(id, """{"rowCap":50}""")
      after.fetchError shouldBe None
      after.rowCapNotice.get should include("50-row run cap")
      storedConfig(id) shouldBe before.copy(_1 = Some(50))
      runRows(id) should have size 50
    }

    "find a column past the old cap, with the same columns in the preview and the run" in {
      val id = source("raise-cap", rowCap = Some(100))
      schemaNames(id) shouldBe Set("id")
      fields(edited(id, """{"rowCap":150}""")) shouldBe Set("id", "late")
      schemaNames(id) shouldBe Set("id", "late")
      serveBucket()
      await(service.preview(id, user)).toOption.get.rows.head.asJsObject.fields.keySet shouldBe Set("id", "late")
      runRows(id).flatMap(_.keySet).toSet shouldBe Set("id", "late")
    }

    "be cleared by null" in {
      val id = source("clear-cap", rowCap = Some(100))
      edited(id, """{"rowCap":null}""").fetchError shouldBe None
      storedConfig(id)._1 shouldBe None
      runRows(id) should have size 130
    }

    "be refused outside its range, writing and reading nothing" in {
      val id     = source("bad-cap", rowCap = Some(100))
      val before = storedConfig(id)
      for (bad <- Seq("0", "25001", "\"many\"")) {
        serveBucket()
        val refusal = patch(id, s"""{"rowCap":$bad}""").left.toOption.get
        refusal shouldBe a[ServiceError.BadRequest]
        refusal.message should include("rowCap")
        requestCount shouldBe 0
      }
      storedConfig(id) shouldBe before
    }
  }

  "a path edit" should {
    "switch from one file to a prefix with every matching file's columns" in {
      val id    = source("to-prefix")
      val after = edited(id, """{"objectKey":"p/","objectMatch":"prefix"}""")
      fields(after) shouldBe Set("id", "old", "fresh")
      schemaNames(id) shouldBe Set("id", "old", "fresh")
      runRows(id) should have size 3
    }

    "switch to the newest match, and back to one file when both match and mode are cleared" in {
      val id = source("to-newest", "p/", Some("prefix"))
      fields(edited(id, """{"refreshMode":"newest"}""")) shouldBe Set("id", "fresh")
      runRows(id) should have size 1
      serveBucket()
      await(service.preview(id, user)).toOption.get.rows should have size 1
      val one = edited(id, """{"objectKey":"p/a.csv","objectMatch":null,"refreshMode":null}""")
      fields(one) shouldBe Set("id", "old")
      storedConfig(id)._3 shouldBe None
      storedConfig(id)._4 shouldBe None
    }

    "refuse clearing the match alone on a newest source, newest without a match, a null or blank path and a wrong type" in {
      val newest = source("newest-kept", "p/", Some("prefix"), Some("newest"))
      val one    = source("one-kept")
      val before = (storedConfig(newest), storedConfig(one))
      for ((id, bad) <- Seq(newest -> """{"objectMatch":null}""", one -> """{"refreshMode":"newest"}""", one -> """{"objectKey":null}""",
          one -> """{"objectKey":""}""", one -> """{"objectMatch":5}""", one -> """{"format":"yaml"}""", one -> "{}", one -> """{"query":"x"}""")) {
        serveBucket()
        withClue(bad)(patch(id, bad).left.toOption.get shouldBe a[ServiceError.BadRequest])
        requestCount shouldBe 0
      }
      (storedConfig(newest), storedConfig(one)) shouldBe before
    }

    "keep the edit and the previous columns, and say why, when the new path cannot be read" in {
      val id    = source("missing-path")
      val after = edited(id, """{"objectKey":"nowhere.json"}""")
      after.fetchError.get.toLowerCase should include("not found")
      after.inferredSchema shouldBe None
      after.source.inferredSchema.map(_.name).toSet shouldBe Set("id", "late")
      storedConfig(id)._2 shouldBe "nowhere.json"
      schemaNames(id) shouldBe Set("id", "late")
    }
  }

  "what an edit reads" should {
    "be what creating the edited source reads, for one file, a prefix and newest" in {
      val cases = Seq(
        ("one", "p/a.csv", None, None, """{"objectKey":"p/a.csv"}"""),
        ("prefix", "p/", Some("prefix"), None, """{"objectKey":"p/","objectMatch":"prefix"}"""),
        ("newest", "p/", Some("prefix"), Some("newest"), """{"objectKey":"p/","objectMatch":"prefix","refreshMode":"newest"}""")
      )
      for ((name, key, objectMatch, mode, config) <- cases) withClue(name) {
        val id      = source(s"reads-$name")
        val asEdit  = requestsOf(edited(id, config))
        val asCreate = requestsOf(create(s"reads-$name-create", key, objectMatch, mode).isRight shouldBe true)
        asEdit._1 should be > 0
        asEdit shouldBe asCreate
      }
    }

    "be nothing when no stored value changes" in {
      val id = source("no-change", rowCap = Some(100))
      for (same <- Seq("""{"rowCap":100}""", """{"objectKey":"data.json"}""", """{"refreshMode":"same"}""", """{"objectMatch":null}""", """{"format":null}""")) {
        serveBucket()
        val response = patch(id, same).fold(err => fail(s"$same: ${err.message}"), identity)
        withClue(same) {
          requestCount shouldBe 0
          response.fetchError shouldBe None
          response.inferredSchema shouldBe None
          response.source.inferredSchema.map(_.name) shouldBe Vector("id")
        }
      }
    }
  }
}

class S3ObjectSourceConfigEditSpec extends AnyWordSpec with S3ObjectSourceFixture with ObjectSourceConfigEditBehaviours

class GcsObjectSourceConfigEditSpec extends AnyWordSpec with GcsObjectSourceFixture with ObjectSourceConfigEditBehaviours
