package com.helio.services.pipelines

import com.helio.domain.connectors.{FakeObject, GcsMultiObjectHarness, MultiObjectHarness, S3MultiObjectHarness}
import com.helio.domain.steps.SelectConfig
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import com.helio.testkit.TempDirectorySupport
import org.apache.pekko.http.scaladsl.model.{HttpResponse, StatusCodes}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json.{JsObject, JsString}

import java.nio.file.Paths
import java.util.UUID

/** HEL-587 tasks 3.5 to 3.7: a real run over an `s3` newest source against the fake bucket and an embedded Postgres: which object it reads, what a
 *  step naming a vanished column does, what a failed run keeps, and that no record or error names the object. */
class NewestObjectRunSpec
    extends AnyWordSpec with Matchers with TempDirectorySupport with PipelineRunServiceSeedSupport with S3MultiObjectHarness {

  override def beforeAll(): Unit = {
    super.beforeAll()
    service = new PipelineRunService(
      pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo, new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/"))(ec),
      outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, s3 = driver
    )(ec)
  }

  private def seedNewestSource(name: String): String = {
    val id     = UUID.randomUUID().toString
    val config = MultiObjectHarness.config(Map("region" -> JsString("us-east-1")), "p/", Some("prefix"), None, None, Some("newest"))
    await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($id, $name, 's3', $config, '00000000-0000-0000-0000-000000000001', now(), now())"""))
    id
  }

  private def file(key: String, day: Int, body: String): FakeObject = FakeObject(key, body, written = Some(f"2026-01-$day%02dT00:00:00.000Z"))

  private def serveAll(objects: FakeObject*): Unit = serve(objects, 1000, _ => None, None)

  private val older = file("p/zz-older-export.csv", 2, "id,stale\n2,n\n")

  "a run over a newest source" should {
    "read only the newest object, and report nothing left out" in {
      val objects = (1 to 250).map(i => file(f"p/$i%03d.csv", if (i == 7) 9 else 1, s"id\n$i\n"))
      serveAll(objects: _*)
      val pid = seedPipeline(seedNewestSource("Latest"))
      seedOutputAtTrunkLast(pid)
      val result = await(service.submit(pid, isDry = false, dummyUser)).toOption.get
      result.sourceTruncated shouldBe false
      result.truncatedReads shouldBe empty
      snapshotRows(pid) shouldBe Vector(JsObject("id" -> JsString("7")))
    }

    "keep a step that names a vanished column running, without that column, as for any other source" in {
      serveAll(older)
      val pid = seedPipeline(seedNewestSource("Changing"))
      await(insertStep(pid, "select", SelectConfig(Vector("id", "stale")), dummyUser))
      seedOutputAtTrunkLast(pid)
      await(service.submit(pid, isDry = false, dummyUser)).isRight shouldBe true
      snapshotRows(pid) shouldBe Vector(JsObject("id" -> JsString("2"), "stale" -> JsString("n")))

      serveAll(older, file("p/aa-latest-export.csv", 9, "id,fresh\n1,y\n"))
      await(service.submit(pid, isDry = false, dummyUser)).isRight shouldBe true
      snapshotRows(pid) shouldBe Vector(JsObject("id" -> JsString("1")))
    }

    "keep the last good output when the newest object cannot be read, and name no key anywhere" in {
      serveAll(older)
      val pid = seedPipeline(seedNewestSource("Refused"))
      seedOutputAtTrunkLast(pid)
      await(service.submit(pid, isDry = false, dummyUser)).isRight shouldBe true
      val output = snapshotRows(pid)

      serve(Seq(older, file("p/aa-latest-export.csv", 9, "id\n1\n")), 1000, _ => Some(HttpResponse(StatusCodes.Forbidden)), None)
      val err = await(service.submit(pid, isDry = false, dummyUser)).left.toOption.get
      err.message should include("may not read")
      err.message should not include "export"
      contentKeys shouldBe List("p/aa-latest-export.csv")
      snapshotRows(pid) shouldBe output
      await(service.history(pid, dummyUser)).toOption.get.toString should not include "latest-export"
    }
  }
}

/** The same choice of object on a run over a `gcs` newest source. */
class GcsNewestObjectRunSpec
    extends AnyWordSpec with Matchers with TempDirectorySupport with PipelineRunServiceSeedSupport with GcsMultiObjectHarness {

  override def beforeAll(): Unit = {
    super.beforeAll()
    service = new PipelineRunService(
      pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo, new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/"))(ec),
      outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, gcs = driver
    )(ec)
  }

  "a run over a gcs newest source" should {
    "read only the newest object" in {
      val id     = UUID.randomUUID().toString
      val config = MultiObjectHarness.config(
        Map("clientEmail" -> JsString("sa@my-project.iam.gserviceaccount.com")), "p/", Some("prefix"), None, None, Some("newest"))
      await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($id, 'Latest', 'gcs', $config, '00000000-0000-0000-0000-000000000001', now(), now())"""))
      serve(Seq(
        FakeObject("p/a.csv", "id\nnew\n", written = Some("2026-01-09T00:00:00Z")),
        FakeObject("p/z.csv", "id\nold\n", written = Some("2026-01-02T00:00:00Z"))
      ), 1000, _ => None, None)
      val pid = seedPipeline(id)
      seedOutputAtTrunkLast(pid)
      await(service.submit(pid, isDry = false, dummyUser)).isRight shouldBe true
      snapshotRows(pid) shouldBe Vector(JsObject("id" -> JsString("new")))
    }
  }
}
