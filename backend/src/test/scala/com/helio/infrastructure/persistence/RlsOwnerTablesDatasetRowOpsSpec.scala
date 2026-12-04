package com.helio.infrastructure.persistence

import com.helio.api.protocols.sources.{DatasetFieldDeclarationPayload, StaticColumnPayload, StaticDataSourceRequest}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.ServiceError
import com.helio.services.sources.DataSourceService
import com.helio.domain.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.sql.Timestamp
import java.time.Instant
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** Part of the split of `RlsOwnerTablesSpec`: see RlsOwnerTablesSpec for the shared setup and rationale. */
class RlsOwnerTablesDatasetRowOpsSpec extends AnyWordSpec with Matchers with RlsOwnerTablesSupport {

  "RLS on dataset_rows" should {

    // HEL-1078 tasks.md 5.8: a genuine non-superuser exercise of `patchRow`/`deleteRow` --
    // `DataSourceService.patchRow`/`deleteRow`'s ACL-scoped `findByIdOwned` check runs on the
    // SAME app-role `ctx` as `appendRows`/`replaceRows` above, so a cross-owner attempt returns
    // `404` (via `findByIdOwned`'s existing not-found semantics), never `403`, and never touches
    // the other owner's row.
    "DataSourceService.patchRow runs as the app role; a cross-owner attempt is 404, never 403, and leaves the row unaffected" in {
      cleanDb()
      val (repo, service, typedSystem) = newDatasetService()
      try {
        val createReq = StaticDataSourceRequest(
          name    = "RLS Patch Base",
          `type`  = "static",
          columns = Vector(StaticColumnPayload("a", "string")),
          rows    = Vector(Vector(JsString("orig")))
        )
        val src = Await.result(service.createStatic(createReq, AuthenticatedUser(ownerA)), 5.seconds) match {
          case Right(s) => s
          case Left(e)  => fail(s"createStatic failed: $e")
        }
        val rowId = await(ctx.withSystemContext(
          sql"SELECT id FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String].head
        ))
        val rowUpdatedAt = await(ctx.withSystemContext(
          sql"SELECT updated_at FROM dataset_rows WHERE id = $rowId".as[Timestamp].head
        )).toInstant.toString

        // Owner B cannot see or patch owner A's source at all -- 404, not 403.
        val crossOwnerAttempt = Await.result(
          service.patchRow(src.id, rowId, rowUpdatedAt, Vector(JsString("hijack")), AuthenticatedUser(ownerB)),
          5.seconds
        )
        crossOwnerAttempt match {
          case Left(_: ServiceError.NotFound) => succeed
          case other                          => fail(s"expected ServiceError.NotFound, got $other")
        }

        val rowsStillOwnerA = await(ctx.withUserContext(ownerA.value)(
          sql"SELECT data FROM dataset_rows WHERE id = $rowId".as[String]
        ))
        rowsStillOwnerA shouldBe Vector("[\"orig\"]")

        // The legitimate owner's own patch still succeeds through the same app-role ctx.
        val ownedPatch = Await.result(
          service.patchRow(src.id, rowId, rowUpdatedAt, Vector(JsString("edited")), AuthenticatedUser(ownerA)),
          5.seconds
        )
        ownedPatch.isRight shouldBe true
      } finally {
        typedSystem.terminate()
      }
    }

    // HEL-1121 tasks.md 4.4 (MUST, PINNED outcomes a-d, design.md D7): listRows's genuine
    // non-superuser RLS exercise -- see design.md's task 4.4 for why each of (a)-(d) is a
    // DIFFERENT layer, and why (c) specifically is the one that proves `dataset_rows_owner`
    // itself (not merely an application-level `owner_id` filter) is doing the denying.
    "DataSourceRepository.listRows RLS boundary (task 4.4, pinned outcomes a-d)" in {
      cleanDb()
      val (repo, service, typedSystem) = newDatasetService()
      try {
        val createReq = StaticDataSourceRequest(
          name    = "RLS List Base",
          `type`  = "static",
          columns = Vector(StaticColumnPayload("a", "string")),
          rows    = Vector(Vector(JsString("orig")))
        )
        val src = Await.result(service.createStatic(createReq, AuthenticatedUser(ownerA)), 5.seconds) match {
          case Right(s) => s
          case Left(e)  => fail(s"createStatic failed: $e")
        }

        // (a) Calling listRows DIRECTLY (bypassing the service's findByIdOwned application-level
        // filter) as a NON-OWNER, under the non-BYPASSRLS test role: data_sources' own FORCE RLS
        // already denies the repository's datasetSchema existence read -- pinned SourceNotFound
        // (i.e. None), exactly like patchRow/deleteRow as a non-owner. This does NOT by itself
        // exercise dataset_rows's own RLS policy -- the query never reaches dataset_rows here.
        val nonOwnerDirect = Await.result(repo.listRows(src.id, None, 200, AuthenticatedUser(ownerB)), 5.seconds)
        nonOwnerDirect shouldBe None

        // (b) Positive control: the OWNER, under the SAME non-BYPASSRLS role, successfully lists.
        val ownerDirect = Await.result(repo.listRows(src.id, None, 200, AuthenticatedUser(ownerA)), 5.seconds)
        ownerDirect shouldBe defined
        ownerDirect.get.rows.map(_.data) shouldBe Vector("[\"orig\"]")

        // (c) The test that actually exercises dataset_rows's own RLS policy: a RAW SELECT
        // directly against dataset_rows (not via listRows) as the non-owner, under the
        // non-BYPASSRLS role -- pinned to return ZERO rows -- contrasted with the SAME raw query
        // on the privileged pool, pinned to return the actual row. This is what proves the
        // dataset_rows_owner policy (V106), not just an application-level owner_id filter, is
        // doing the denying.
        val rawAsNonOwner = await(ctx.withUserContext(ownerB.value)(
          sql"SELECT id FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        rawAsNonOwner shouldBe empty
        val rawPrivileged = await(ctx.withSystemContext(
          sql"SELECT id FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        rawPrivileged should have size 1

        // (d) listRows's own SQL has no additional owner_id/ACL predicate of its own beyond
        // data_source_id = ? -- RLS, not application code, enforces the boundary at this layer.
        // The real assertion for this property is NOT here: this spec's `ctx` is two-role
        // (`helio_app_test`, non-superuser/non-BYPASSRLS, for `withUserContext`; `helio_privileged`,
        // BYPASSRLS, for `withSystemContext`), but BOTH roles see every row through their own RLS
        // posture -- neither can by itself distinguish "listRows has no app-level predicate" from
        // "predicate that happens to match", since RLS alone already explains what (a)/(c) observe.
        // `DataSourceRepositoryListRowsAndSchemaSpec`'s "listRows returns the source's rows regardless of which
        // AuthenticatedUser drives the DBIO context" test (DataSourceRepositoryListRowsAndSchemaSpec.scala:125)
        // is the one that actually pins this: it calls `listRows` with TWO different
        // `AuthenticatedUser`s under a `ctx` that has no RLS at all, and asserts both return the
        // identical row set -- which is only possible if `listRows`'s query has no owner-scoped
        // predicate of its own (an owner-scoped predicate would have filtered `owner2`'s call to
        // empty). See that test for the property; (a)/(c) above are what pin the RLS-does-the-
        // denying half of D7 under a genuine non-BYPASSRLS role.
      } finally {
        typedSystem.terminate()
      }
    }

    // HEL-1124 tasks.md 6.1 / design.md Decision 7: the same (a)/(b)/(c) structure as
    // `listRows` above, extended to `updateDatasetSchema` -- (a) a non-owner repository call is
    // denied/no-effect, (b) the owner's own call succeeds (positive control), (c) a RAW
    // non-owner SELECT/UPDATE directly against `dataset_rows` (bypassing the service/repository
    // entirely) is denied by `dataset_rows`' OWN RLS policy, contrasted against the same query on
    // the privileged pool -- proving it isn't merely `data_sources`' existence-check policy doing
    // the denying. Plus: a cross-owner write attempt leaves the true owner's rows byte-identical.
    "DataSourceRepository.updateDatasetSchema RLS boundary (task 6.1, pinned outcomes a-c)" in {
      cleanDb()
      val (repo, service, typedSystem) = newDatasetService()
      try {
        val createReq = StaticDataSourceRequest(
          name    = "RLS Schema Update Base",
          `type`  = "static",
          columns = Vector(StaticColumnPayload("a", "string")),
          rows    = Vector(Vector(JsString("orig")))
        )
        val src = Await.result(service.createStatic(createReq, AuthenticatedUser(ownerA)), 5.seconds) match {
          case Right(s) => s
          case Left(e)  => fail(s"createStatic failed: $e")
        }
        val payload = Vector(DatasetFieldDeclarationPayload(name = "renamed", previousName = Some("a"), `type` = "string"))

        // (a) Calling updateDatasetSchema DIRECTLY (bypassing the service's findByIdOwned
        // application-level filter) as a NON-OWNER, under the non-BYPASSRLS test role:
        // data_sources' own FORCE RLS denies the repository's existence read -- pinned to `None`,
        // exactly like every other row-mutating method as a non-owner.
        val nonOwnerDirect = Await.result(
          repo.updateDatasetSchema(src.id, payload, confirmDrop = false, Instant.now(), AuthenticatedUser(ownerB)),
          5.seconds
        )
        nonOwnerDirect shouldBe None

        // (b) Positive control: the OWNER, under the SAME non-BYPASSRLS role, successfully edits.
        val ownerDirect = Await.result(
          repo.updateDatasetSchema(src.id, payload, confirmDrop = false, Instant.now(), AuthenticatedUser(ownerA)),
          5.seconds
        )
        ownerDirect shouldBe defined
        ownerDirect.get shouldBe a[Right[_, _]]

        // (c) The test that actually exercises dataset_rows' own RLS policy: a RAW UPDATE
        // directly against dataset_rows (not via the repository) as the non-owner, under the
        // non-BYPASSRLS role -- pinned to affect ZERO rows -- contrasted with the SAME raw
        // UPDATE on the privileged pool, pinned to affect the actual row.
        val tamperedJson = """["tampered"]"""
        val rawUpdateAsNonOwner = await(ctx.withUserContext(ownerB.value)(
          sqlu"UPDATE dataset_rows SET data = ${tamperedJson}::jsonb WHERE data_source_id = ${src.id.value}"
        ))
        rawUpdateAsNonOwner shouldBe 0

        val currentData = await(ctx.withSystemContext(
          sql"SELECT data FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        currentData should not contain tamperedJson

        val rawUpdateAsOwnerViaPrivileged = await(ctx.withSystemContext(
          sqlu"UPDATE dataset_rows SET data = data WHERE data_source_id = ${src.id.value}"
        ))
        rawUpdateAsOwnerViaPrivileged shouldBe 1

        // The true owner's rows are byte-identical to what (b) actually wrote.
        val ownerRows = await(ctx.withUserContext(ownerA.value)(
          sql"SELECT data FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        ownerRows shouldBe Vector("[\"orig\"]")
      } finally {
        typedSystem.terminate()
      }
    }

    "DataSourceService.deleteRow runs as the app role; a cross-owner attempt is 404, never 403, and leaves the row unaffected" in {
      cleanDb()
      val (repo, service, typedSystem) = newDatasetService()
      try {
        val createReq = StaticDataSourceRequest(
          name    = "RLS Delete Base",
          `type`  = "static",
          columns = Vector(StaticColumnPayload("a", "string")),
          rows    = Vector(Vector(JsString("orig")))
        )
        val src = Await.result(service.createStatic(createReq, AuthenticatedUser(ownerA)), 5.seconds) match {
          case Right(s) => s
          case Left(e)  => fail(s"createStatic failed: $e")
        }
        val rowId = await(ctx.withSystemContext(
          sql"SELECT id FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String].head
        ))
        val rowUpdatedAt = await(ctx.withSystemContext(
          sql"SELECT updated_at FROM dataset_rows WHERE id = $rowId".as[Timestamp].head
        )).toInstant.toString

        val crossOwnerAttempt = Await.result(
          service.deleteRow(src.id, rowId, rowUpdatedAt, AuthenticatedUser(ownerB)),
          5.seconds
        )
        crossOwnerAttempt match {
          case Left(_: ServiceError.NotFound) => succeed
          case other                          => fail(s"expected ServiceError.NotFound, got $other")
        }

        val rowStillExists = await(ctx.withUserContext(ownerA.value)(
          sql"SELECT data FROM dataset_rows WHERE id = $rowId".as[String]
        ))
        rowStillExists shouldBe Vector("[\"orig\"]")

        val ownedDelete = Await.result(
          service.deleteRow(src.id, rowId, rowUpdatedAt, AuthenticatedUser(ownerA)),
          5.seconds
        )
        ownedDelete.isRight shouldBe true
      } finally {
        typedSystem.terminate()
      }
    }

    // HEL-1122 tasks.md 1.6: the new declared-schema read reuses the SAME `findByIdOwned`/
    // `getDeclaredSchema` pattern every other row route already exercises under this non-
    // superuser role -- this is a regression check, not new RLS policy work (design.md D2).
    "DataSourceService.getDatasetSchema runs as the app role; a cross-owner attempt is 404, never 403" in {
      cleanDb()
      val (repo, service, typedSystem) = newDatasetService()
      try {
        val createReq = StaticDataSourceRequest(
          name    = "RLS Schema Base",
          `type`  = "static",
          columns = Vector(StaticColumnPayload("a", "string", required = Some(true))),
          rows    = Vector(Vector(JsString("orig")))
        )
        val src = Await.result(service.createStatic(createReq, AuthenticatedUser(ownerA)), 5.seconds) match {
          case Right(s) => s
          case Left(e)  => fail(s"createStatic failed: $e")
        }

        val crossOwnerAttempt = Await.result(service.getDatasetSchema(src.id, AuthenticatedUser(ownerB)), 5.seconds)
        crossOwnerAttempt match {
          case Left(_: ServiceError.NotFound) => succeed
          case other                          => fail(s"expected ServiceError.NotFound, got $other")
        }

        val ownedRead = Await.result(service.getDatasetSchema(src.id, AuthenticatedUser(ownerA)), 5.seconds)
        ownedRead match {
          case Right(schema) => schema.fields.map(_.name) shouldBe Vector("a")
          case Left(e)        => fail(s"expected Right, got $e")
        }
      } finally {
        typedSystem.terminate()
      }
    }
  }
}
