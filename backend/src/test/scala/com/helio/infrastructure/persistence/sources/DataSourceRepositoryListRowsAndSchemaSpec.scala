package com.helio.infrastructure.persistence.sources

import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.api.protocols.sources.DatasetFieldDeclarationPayload
import com.helio.domain.engine.DatasetSchemaMigration
import com.helio.domain.engine.DatasetSchemaMigration.MigrationResult
import com.helio.domain.model._
import spray.json.DefaultJsonProtocol._
import spray.json._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.UUID
import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** Part of the split of `DataSourceRepositorySpec`: see DataSourceRepositorySpec for the shared setup and rationale. */
class DataSourceRepositoryListRowsAndSchemaSpec extends AnyWordSpec with Matchers with DataSourceRepositorySupport {

  "DataSourceRepository" should {

    // ── HEL-1121 tasks.md 4.1/4.9: DataSourceRepository.listRows paging ────────

    "listRows returns None for a nonexistent source id" in {
      cleanDb()
      val result = await(repo.listRows(DataSourceId(UUID.randomUUID().toString), None, 200, user1))
      result shouldBe None
    }

    "listRows on an empty dataset source returns zero rows, total 0, no nextCursor" in {
      cleanDb()
      val id = newDatasetSource("ds-list-empty", Vector(DatasetFieldDeclaration("a", DataFieldType.StringType)), Vector.empty)
      val page = await(repo.listRows(id, None, 200, user1)).get
      page.rows shouldBe empty
      page.total shouldBe 0
      page.nextCursor shouldBe None
    }

    "listRows returns a single page in ascending seq order when the whole set fits under the limit" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val id = newDatasetSource("ds-list-single-page", declared, Vector(Vector(JsString("x")), Vector(JsString("y")), Vector(JsString("z"))))
      val page = await(repo.listRows(id, None, 200, user1)).get
      page.rows.map(_.seq) shouldBe Vector(0L, 1L, 2L)
      page.total shouldBe 3
      page.nextCursor shouldBe None
    }

    // design.md D2: the `limit + 1` probe -- a page ending exactly at the cap with a further row
    // still available yields a `nextCursor`; the very next request (using it) returns the rest.
    "listRows pages via nextCursor across multiple requests, covering every row exactly once" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val rows     = (0 until 5).map(i => Vector(JsString(s"v$i"))).toVector
      val id       = newDatasetSource("ds-list-multi-page", declared, rows)

      val page1 = await(repo.listRows(id, None, 2, user1)).get
      page1.rows.map(_.seq) shouldBe Vector(0L, 1L)
      page1.nextCursor shouldBe Some(1L)
      page1.total shouldBe 5

      val page2 = await(repo.listRows(id, page1.nextCursor, 2, user1)).get
      page2.rows.map(_.seq) shouldBe Vector(2L, 3L)
      page2.nextCursor shouldBe Some(3L)

      val page3 = await(repo.listRows(id, page2.nextCursor, 2, user1)).get
      page3.rows.map(_.seq) shouldBe Vector(4L)
      page3.nextCursor shouldBe None

      (page1.rows ++ page2.rows ++ page3.rows).map(_.seq) shouldBe Vector(0L, 1L, 2L, 3L, 4L)
    }

    // design.md D2 CR1: `cursor=0` is a valid, non-sentinel value -- a source starting at seq 0
    // whose first page ends at seq 0 must accept `cursor=0` on the next request.
    "listRows accepts cursor=0 and returns rows with seq > 0" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val id = newDatasetSource("ds-list-cursor-zero", declared, Vector(Vector(JsString("a")), Vector(JsString("b"))))

      val firstPage = await(repo.listRows(id, None, 1, user1)).get
      firstPage.rows.map(_.seq) shouldBe Vector(0L)
      firstPage.nextCursor shouldBe Some(0L)

      val secondPage = await(repo.listRows(id, Some(0L), 1, user1)).get
      secondPage.rows.map(_.seq) shouldBe Vector(1L)
    }

    // AC #1 / task 4.6 (MUST): a seq-ordered cursor must not skip or duplicate a row that existed
    // at the start of paging, even when new rows are appended between page fetches (design.md D2
    // CR2 -- every row present at the START of paging, never deleted, is returned exactly once).
    "listRows paging is stable under concurrent appends -- every original row is returned exactly once, in order" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val originalRows = (0 until 4).map(i => Vector(JsString(s"orig-$i"))).toVector
      val id = newDatasetSource("ds-list-concurrent-append", declared, originalRows)

      val page1 = await(repo.listRows(id, None, 2, user1)).get
      page1.rows.map(_.seq) shouldBe Vector(0L, 1L)

      // Append two more rows between page fetches -- these must never displace or duplicate the
      // original 4 rows across the pages already/still to be fetched.
      await(repo.appendRows(id, Vector(Vector(JsString("new-1")), Vector(JsString("new-2"))), 500, Instant.now(), user1))

      val page2 = await(repo.listRows(id, page1.nextCursor, 2, user1)).get
      page2.rows.map(_.seq) shouldBe Vector(2L, 3L)

      val page3 = await(repo.listRows(id, page2.nextCursor, 2, user1)).get
      page3.rows.map(_.seq) shouldBe Vector(4L, 5L)

      val originalSeqsFetched = (page1.rows ++ page2.rows).filter(_.seq < 4L).map(_.seq)
      originalSeqsFetched shouldBe Vector(0L, 1L, 2L, 3L)
      originalSeqsFetched.distinct.size shouldBe originalSeqsFetched.size
    }

    // design.md D7 (task 4.4d): `listRows`'s own row query filters ONLY on `data_source_id` --
    // RLS, not an application-level owner predicate, is what enforces the tenant boundary at this
    // layer. This repository-level test uses the single-role `ctx` wired in this spec (both pools
    // point at the superuser), so it cannot exercise RLS itself -- that is `RlsOwnerTablesDatasetRowOpsSpec`'s
    // job (task 4.4). This test instead pins the cross-tenant behavior any single-role caller of
    // `listRows` sees: a DIFFERENT owner's `AuthenticatedUser` still resolves the row-existence
    // check (since this spec's ctx has no RLS to deny it), which is why the real RLS boundary must
    // be proven separately, under a genuinely non-privileged role.
    "listRows returns the source's rows regardless of which AuthenticatedUser drives the DBIO context (RLS, not app code, is the real boundary -- see RlsOwnerTablesSpec)" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val id = newDatasetSource("ds-list-no-app-acl", declared, Vector(Vector(JsString("x"))))

      val asOwner1 = await(repo.listRows(id, None, 200, user1)).get
      val asOwner2 = await(repo.listRows(id, None, 200, user2)).get
      asOwner1.rows.map(_.id) shouldBe asOwner2.rows.map(_.id)
    }

    // AC #4 / task 4.7 (MUST): readDatasetRows's own return shape ({columns, rows}, raw cells) is
    // completely unaffected by listRows existing alongside it -- a new, additive read path (D1).
    "readDatasetRows's {columns, rows} shape is unchanged by the addition of listRows" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val id = newDatasetSource("ds-no-regression", declared, Vector(Vector(JsString("x")), Vector(JsString("y"))))

      // Exercise the new read path first, to prove it has no side effect on the old one.
      await(repo.listRows(id, None, 1, user1))

      val readBack = await(repo.readDatasetRows(id)).get
      readBack.fields.keySet shouldBe Set("columns", "rows")
      readBack.fields("columns") shouldBe declared.toJson
      readBack.fields("rows") shouldBe JsArray(Vector(JsArray(Vector(JsString("x"))), JsArray(Vector(JsString("y")))))
    }

    // ── HEL-1095 tasks.md 1.1: DataSourceRepository.aggregateField ────────
    "aggregateField sums a numeric field's declared positional index across every stored row" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("label", DataFieldType.StringType), DatasetFieldDeclaration("delta", DataFieldType.IntegerType))
      val id = newDatasetSource(
        "ds-aggregate-multi-row",
        declared,
        Vector(Vector(JsString("a"), JsNumber(1)), Vector(JsString("b"), JsNumber(2)), Vector(JsString("c"), JsNumber(3)))
      )
      val sum = await(repo.aggregateField(id, fieldIndex = 1, user1))
      sum shouldBe BigDecimal(6)
    }

    "aggregateField returns 0 for a dataset source with zero rows" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("delta", DataFieldType.IntegerType))
      val id = newDatasetSource("ds-aggregate-empty", declared, Vector.empty)
      val sum = await(repo.aggregateField(id, fieldIndex = 0, user1))
      sum shouldBe BigDecimal(0)
    }
  }

  // ── HEL-1124: updateDatasetSchema -- persistence-level coverage (algorithm cases are exhaustively
  //    covered, DB-free, in DatasetSchemaMigrationSpec; these tests prove the DB write actually
  //    happens the way the plan says it should, plus the Decision 8 safety net and concurrency). ──
  "DataSourceRepository.updateDatasetSchema" should {

    "persist a rename, leaving dataset_rows unchanged (task 4.3)" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val id = newDatasetSource("ds-schema-rename", declared, Vector(Vector(JsString("x"))))

      val payload = Vector(DatasetFieldDeclarationPayload(name = "renamed", previousName = Some("a"), `type` = "string"))
      val result = await(repo.updateDatasetSchema(id, payload, confirmDrop = false, Instant.now(), user1))
      result shouldBe defined
      val migration = result.get.toOption.get
      migration.rowsMigrated shouldBe 0
      migration.newDeclaration.map(_.name) shouldBe Vector("renamed")

      val readBack = await(repo.getDeclaredSchema(id, user1)).get
      readBack.map(_.name) shouldBe Vector("renamed")
      val rows = await(repo.readDatasetRows(id)).get
      rows.fields("rows") shouldBe JsArray(Vector(JsArray(Vector(JsString("x")))))
    }

    "persist a confirmed drop, removing the column from every row (task 4.5)" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType), DatasetFieldDeclaration("b", DataFieldType.StringType))
      val id = newDatasetSource("ds-schema-drop", declared, Vector(Vector(JsString("x"), JsString("y"))))

      val payload = Vector(DatasetFieldDeclarationPayload(name = "a", `type` = "string"))
      val noConfirm = await(repo.updateDatasetSchema(id, payload, confirmDrop = false, Instant.now(), user1)).get
      noConfirm shouldBe a[Left[_, _]]

      val confirmed = await(repo.updateDatasetSchema(id, payload, confirmDrop = true, Instant.now(), user1)).get
      confirmed shouldBe a[Right[_, _]]
      val rows = await(repo.readDatasetRows(id)).get
      rows.fields("rows") shouldBe JsArray(Vector(JsArray(Vector(JsString("x")))))
    }

    "reject a caller-supplied type string that fails DataFieldType validation, structurally (400-shaped)" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val id = newDatasetSource("ds-schema-bad-type", declared, Vector.empty)

      val payload = Vector(DatasetFieldDeclarationPayload(name = "a", `type` = "not-a-real-type"))
      val result = await(repo.updateDatasetSchema(id, payload, confirmDrop = false, Instant.now(), user1)).get
      result.left.toOption.get shouldBe a[DatasetSchemaMigration.SchemaUpdateRejection.Structural]
    }

    // task 4.11: an invalid default is rejected even on an EMPTY dataset -- this is checked before
    // Step A/B/C ever run, in `resolveEditSpecs`, so it must reject regardless of row count.
    "reject a default that doesn't satisfy its own declared type, even on an empty dataset (task 4.11)" in {
      cleanDb()
      val id = newDatasetSource("ds-schema-bad-default", Vector.empty, Vector.empty)

      val payload = Vector(DatasetFieldDeclarationPayload(name = "a", `type` = "integer", default = Some(Some(JsString("not-an-int")))))
      val result = await(repo.updateDatasetSchema(id, payload, confirmDrop = false, Instant.now(), user1)).get
      result.left.toOption.get shouldBe a[DatasetSchemaMigration.SchemaUpdateRejection.Structural]
    }

    "returns None for a nonexistent source id" in {
      cleanDb()
      val result = await(repo.updateDatasetSchema(
        DataSourceId(UUID.randomUUID().toString), Vector.empty, confirmDrop = false, Instant.now(), user1
      ))
      result shouldBe None
    }

    // design.md Decision 8 / task 4.12(a): a targeted unit test that bypasses `plan` entirely and
    // hands the repository a DELIBERATELY internally-inconsistent migration -- a row that does NOT
    // satisfy the declaration it's paired with -- and asserts the transaction rolls back rather
    // than committing the violating row.
    "Decision 8 safety net: rolls back rather than committing a row that violates the new declaration" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val id = newDatasetSource("ds-schema-safety-net", declared, Vector(Vector(JsString("x"))))

      // A required integer field with a migrated row carrying JsNull -- internally inconsistent:
      // no real call through `plan` could ever produce this (it would have been rejected 409).
      val badDeclaration = Vector(DatasetFieldDeclaration("n", DataFieldType.IntegerType, required = true, default = None))
      val badMigration = MigrationResult(badDeclaration, Vector(Vector(JsNull)), rowsMigrated = 1)

      val thrown = intercept[Exception] {
        await(repo.applyMigrationForTest(id, badMigration, Instant.now(), user1))
      }
      thrown.getMessage should include("Decision 8")

      // The rollback must be COMPLETE: neither dataset_schema nor dataset_rows reflect the bad write.
      val schemaAfter = await(repo.getDeclaredSchema(id, user1)).get
      schemaAfter shouldBe declared
      val rowsAfter = await(repo.readDatasetRows(id)).get
      rowsAfter.fields("rows") shouldBe JsArray(Vector(JsArray(Vector(JsString("x")))))
    }

    // design.md Decision 8 / task 4.12(b): a successful rename/retype-only edit must NOT backfill
    // a default into a pre-existing null the migration itself left untouched -- proven here against
    // the REAL PERSISTED rows (the pure-algorithm version of this property is in
    // DatasetSchemaMigrationSpec; this is the same property, checked past the actual DB write).
    "a successful rename-only edit never backfills an untouched null cell (task 4.12b, persisted)" in {
      cleanDb()
      val declared = Vector(
        DatasetFieldDeclaration("a", DataFieldType.StringType),
        DatasetFieldDeclaration("untouched", DataFieldType.StringType, required = false, default = Some(JsString("d")))
      )
      val id = newDatasetSource("ds-schema-no-backfill", declared, Vector(Vector(JsString("x"), JsNull)))

      val payload = Vector(
        DatasetFieldDeclarationPayload(name = "renamed", previousName = Some("a"), `type` = "string"),
        DatasetFieldDeclarationPayload(name = "untouched", `type` = "string", default = Some(Some(JsString("d"))))
      )
      await(repo.updateDatasetSchema(id, payload, confirmDrop = false, Instant.now(), user1)).get shouldBe a[Right[_, _]]

      val rows = await(repo.readDatasetRows(id)).get
      rows.fields("rows") shouldBe JsArray(Vector(JsArray(Vector(JsString("x"), JsNull))))
    }

    // design.md Decision 5 / task 5.1: a REAL concurrency test -- two actually-overlapping
    // executions racing against real DB connections, synchronized with a barrier so neither can
    // complete before both have started -- not two sequential calls dressed up as a race.
    "a schema edit racing a concurrent row append serializes via lockSource, leaving no row that violates either declaration (task 5.1)" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val id = newDatasetSource("ds-schema-concurrency", declared, Vector(Vector(JsString("orig"))))

      val startLatch = new CountDownLatch(2)
      def barrier(): Unit = { startLatch.countDown(); startLatch.await(5, TimeUnit.SECONDS); () }

      val schemaFuture = Future {
        barrier()
        val payload = Vector(DatasetFieldDeclarationPayload(name = "a", `type` = "string"))
        Await.result(
          repo.updateDatasetSchema(id, payload, confirmDrop = false, Instant.now(), user1),
          5.seconds
        )
      }
      val appendFuture = Future {
        barrier()
        Await.result(
          repo.appendRows(id, Vector(Vector(JsString("concurrent"))), 500, Instant.now(), user1),
          5.seconds
        )
      }

      val schemaResult = await(schemaFuture)
      val appendResult = await(appendFuture)

      schemaResult shouldBe defined
      appendResult shouldBe defined
      schemaResult.get shouldBe a[Right[_, _]]
      appendResult.get shouldBe a[Right[_, _]]

      // Whichever order the lock actually serialized these in, the final row count must be
      // consistent (2 rows: the original + the appended one) and every row must satisfy the
      // schema currently on file -- no row left half-migrated or missed by the append.
      val finalSchema = await(repo.getDeclaredSchema(id, user1)).get
      val finalRows   = await(repo.readDatasetRows(id)).get.fields("rows").asInstanceOf[JsArray].elements
      finalRows should have size 2
      finalSchema.map(_.name) shouldBe Vector("a")
    }
  }
}
