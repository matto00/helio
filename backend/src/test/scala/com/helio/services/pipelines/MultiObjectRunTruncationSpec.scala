package com.helio.services.pipelines

import com.helio.domain.connectors.{FakeObject, MultiObjectHarness, S3MultiObjectHarness}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import com.helio.testkit.TempDirectorySupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json.JsString

import java.nio.file.Paths
import java.util.UUID

/** HEL-583 task 7.7: a real run over an `s3` prefix source against the fake bucket and an embedded Postgres: the signal on the run result, its
 *  stored record, and the exact clause. */
class MultiObjectRunTruncationSpec
    extends AnyWordSpec with Matchers with TempDirectorySupport with PipelineRunServiceSeedSupport with S3MultiObjectHarness {

  override def beforeAll(): Unit = {
    super.beforeAll()
    service = new PipelineRunService(
      pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo, new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/"))(ec),
      outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, s3 = driver
    )(ec)
  }

  private def seedPrefixSource(name: String, rowCap: Option[Int] = None): String = {
    val id     = UUID.randomUUID().toString
    val config = MultiObjectHarness.config(Map("region" -> JsString("us-east-1")), "p/", Some("prefix"), None, rowCap)
    await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($id, $name, 's3', $config, '00000000-0000-0000-0000-000000000001', now(), now())"""))
    id
  }

  private def oneRowObjects(n: Int) = (1 to n).map(i => FakeObject(f"p/$i%03d.csv", s"a\n$i\n"))

  private def run(dsId: String) = {
    val pid    = seedPipeline(dsId)
    val result = await(service.submit(pid, isDry = false, dummyUser)).toOption.get
    val record = await(service.history(pid, dummyUser)).toOption.get.head.truncation.get
    (result, record)
  }

  private val consequence =
    " Results computed from this run — including any filter, sort, or aggregate — describe only that partial population, not the full source."

  "a run over a prefix that matches more than 200 objects" should {
    "report the objects left out, with the whole clause, on the result and on the stored record" in {
      serve(oneRowObjects(250), 1000, _ => None, None)
      val (result, record) = run(seedPrefixSource("Daily exports"))
      val notice = "Source \"Daily exports\" truncated: this run read the first 200 matching objects in name order (200 rows), because one read covers " +
        "at most 200 objects, 64 MiB and 10 pages of names, so other matching objects may have been left out (the total number of rows is not known)." +
        consequence
      result.sourceTruncated shouldBe true
      result.sourceRowCount shouldBe 200
      result.truncationNotice shouldBe Some(notice)
      result.truncatedReads.map(_.objectsRead) shouldBe Vector(Some(200))
      record.truncated shouldBe true
      record.reads.map(_.objectsRead) shouldBe Vector(Some(200))
      record.notice shouldBe Some(notice)
    }
  }

  "a run the row cap cut" should {
    "use the row-cap clause and no objectsRead, even with objects left out too" in {
      serve(oneRowObjects(250), 1000, _ => None, None)
      val (result, record) = run(seedPrefixSource("Capped", rowCap = Some(3)))
      result.truncationNotice.get should startWith("Source \"Capped\" truncated: this run read the first 3 rows returned because of the 3-row run cap")
      result.truncatedReads.map(_.objectsRead) shouldBe Vector(None)
      record.reads.map(_.objectsRead) shouldBe Vector(None)
    }
  }

  "a run that reads every object under the cap" should {
    "report no truncation" in {
      serve(oneRowObjects(3), 1000, _ => None, None)
      val (result, record) = run(seedPrefixSource("Whole"))
      result.sourceTruncated shouldBe false
      result.truncationNotice shouldBe None
      record.truncated shouldBe false
    }
  }

  "a stored entry written before objectsRead existed" should {
    "still decode, with none" in {
      serve(oneRowObjects(3), 1000, _ => None, None)
      val dsId = seedPrefixSource("Old")
      val pid  = seedPipeline(dsId)
      await(service.submit(pid, isDry = false, dummyUser)).isRight shouldBe true
      val old = """{"primaryAvailableRowCount":null,"reads":[{"dataSourceName":"Old","rowsRead":3,"availableRowCount":null,"rowCap":3}]}"""
      await(db.run(sqlu"UPDATE pipeline_runs SET truncated_reads = $old::jsonb WHERE pipeline_id = ${pid.value}"))
      val record = await(service.history(pid, dummyUser)).toOption.get.head.truncation.get
      record.reads.map(_.objectsRead) shouldBe Vector(None)
      record.truncated shouldBe true
    }
  }
}
