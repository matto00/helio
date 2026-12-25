package com.helio.services.pipelines

import com.helio.domain.connectors.{FakeObject, MultiObjectHarness, S3MultiObjectHarness}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import com.helio.testkit.TempDirectorySupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json.{JsObject, JsString}

import java.nio.file.Paths
import java.util.UUID

/** HEL-587 task 1.1: a guard that passes on the base commit and must keep passing: a run whose read of an object source fails leaves the last
 *  successful run's output in place. */
class ObjectSourceRunGuardSpec
    extends AnyWordSpec with Matchers with TempDirectorySupport with PipelineRunServiceSeedSupport with S3MultiObjectHarness {

  override def beforeAll(): Unit = {
    super.beforeAll()
    service = new PipelineRunService(
      pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo, new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/"))(ec),
      outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, s3 = driver
    )(ec)
  }

  "a failed run over a prefix source" should {
    "leave the last successful run's output in place" in {
      val dsId   = UUID.randomUUID().toString
      val config = MultiObjectHarness.config(Map("region" -> JsString("us-east-1")), "p/", Some("prefix"), None, None)
      await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($dsId, 'guarded', 's3', $config, '00000000-0000-0000-0000-000000000001', now(), now())"""))
      val pid = seedPipeline(dsId)
      seedOutputAtTrunkLast(pid)

      serve(Seq(FakeObject("p/1.csv", "a\nkept\n")), 1000, _ => None, None)
      await(service.submit(pid, isDry = false, dummyUser)).isRight shouldBe true
      val output = snapshotRows(pid)
      output shouldBe Vector(JsObject("a" -> JsString("kept")))

      serve(Seq(FakeObject("p/1.csv", "a\nnewer\n")), 1000, _ => None, Some(403))
      await(service.submit(pid, isDry = false, dummyUser)).isLeft shouldBe true
      snapshotRows(pid) shouldBe output
    }
  }
}
