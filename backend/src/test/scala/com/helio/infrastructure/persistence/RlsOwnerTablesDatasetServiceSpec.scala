package com.helio.infrastructure.persistence

import com.helio.api.protocols.sources.{StaticColumnPayload, StaticDataPayload, StaticDataSourceRequest}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.sources.DataSourceService
import com.helio.domain.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** Part of the split of `RlsOwnerTablesSpec`: see RlsOwnerTablesSpec for the shared setup and rationale. */
class RlsOwnerTablesDatasetServiceSpec extends AnyWordSpec with Matchers with RlsOwnerTablesSupport {

  "RLS on dataset_rows" should {


    // skeptic-final-1.md CR2 probe (c): with `new DataSourceService(null, fileSystem)` this test
    // still passed, because the reject path returns `Future.successful(Left(...))` BEFORE any
    // repository call -- no SQL runs as any role at all. This test therefore guards "validation
    // precedes the repository call", not RLS; the three tests below are the real RLS exercise.
    "a rejected DatasetRowValidator write leaves no dataset_rows row (guards: validation precedes the repository call, not RLS)" in {
      cleanDb()
      val (_, service, typedSystem) = newDatasetService()
      try {
        val req = StaticDataSourceRequest(
          name    = "RLS Reject",
          `type`  = "static",
          columns = Vector(StaticColumnPayload("age", "integer")),
          rows    = Vector(Vector(JsString("not-an-integer")))
        )
        val result = Await.result(service.createStatic(req, AuthenticatedUser(ownerA)), 5.seconds)
        result.isLeft shouldBe true

        val rowCount = await(ctx.withSystemContext(sql"SELECT count(*) FROM dataset_rows".as[Long].head))
        rowCount shouldBe 0L
        val sourceCount = await(ctx.withSystemContext(sql"SELECT count(*) FROM data_sources WHERE name = 'RLS Reject'".as[Long].head))
        sourceCount shouldBe 0L
      } finally {
        typedSystem.terminate()
      }
    }

    // skeptic-final-1.md CR2: a genuine non-superuser exercise -- create runs as ownerA's app-role
    // context, the default-fill actually persists, and RLS confines the resulting rows to ownerA.
    "an accepted createStatic with a default-fill runs as the app role and is RLS-scoped to its owner" in {
      cleanDb()
      val (repo, service, typedSystem) = newDatasetService()
      try {
        val req = StaticDataSourceRequest(
          name    = "RLS Accepted Create",
          `type`  = "static",
          columns = Vector(StaticColumnPayload("age", "integer", required = Some(true), default = Some(JsNumber(0)))),
          rows    = Vector(Vector(JsNull))
        )
        val src = Await.result(service.createStatic(req, AuthenticatedUser(ownerA)), 5.seconds) match {
          case Right(s) => s
          case Left(e)  => fail(s"createStatic failed: $e")
        }

        // The persisted declaration carries required/default (not just name/type).
        val declJson = await(ctx.withSystemContext(
          sql"SELECT dataset_schema FROM data_sources WHERE id = ${src.id.value}".as[String].head
        )).parseJson.asInstanceOf[JsArray].elements.head.asJsObject
        declJson.fields("required") shouldBe JsBoolean(true)
        declJson.fields("default")  shouldBe JsNumber(0)

        // ownerA (the app role, via withUserContext) sees the row; ownerB does not.
        val rowsAsOwner = await(ctx.withUserContext(ownerA.value)(
          sql"SELECT data FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        rowsAsOwner shouldBe Vector("[0]")
        val rowsAsOther = await(ctx.withUserContext(ownerB.value)(
          sql"SELECT data FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        rowsAsOther shouldBe empty
      } finally {
        typedSystem.terminate()
      }
    }

    // skeptic-final-1.md CR2: an accepted refresh, and a subsequent REJECTED refresh, both
    // exercised through the app-role `ctx` -- the rejected refresh must leave the prior accepted
    // rows untouched and still owner-scoped.
    "an accepted refresh runs as the app role and a subsequent rejected refresh leaves its rows intact, still RLS-scoped" in {
      cleanDb()
      val (repo, service, typedSystem) = newDatasetService()
      try {
        val createReq = StaticDataSourceRequest(
          name    = "RLS Accepted Refresh",
          `type`  = "static",
          columns = Vector(StaticColumnPayload("age", "integer")),
          rows    = Vector(Vector(JsNumber(1)))
        )
        val src = Await.result(service.createStatic(createReq, AuthenticatedUser(ownerA)), 5.seconds) match {
          case Right(s) => s
          case Left(e)  => fail(s"createStatic failed: $e")
        }

        // Accepted refresh: a required field backed by a default-fill.
        val acceptedRefresh = StaticDataPayload(
          columns = Vector(StaticColumnPayload("age", "integer", required = Some(true), default = Some(JsNumber(7)))),
          rows    = Vector(Vector[JsValue](JsNull))
        )
        val refreshResult = Await.result(service.refresh(src.id, Some(acceptedRefresh), AuthenticatedUser(ownerA)), 5.seconds)
        refreshResult.isRight shouldBe true

        val rowsAfterAccepted = await(ctx.withUserContext(ownerA.value)(
          sql"SELECT data FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        rowsAfterAccepted shouldBe Vector("[7]")
        val rowsAsOtherAfterAccepted = await(ctx.withUserContext(ownerB.value)(
          sql"SELECT data FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        rowsAsOtherAfterAccepted shouldBe empty

        // Rejected refresh: must leave the just-accepted rows (age=7) untouched.
        val rejectedRefresh = StaticDataPayload(
          columns = Vector(StaticColumnPayload("age", "integer")),
          rows    = Vector(Vector[JsValue](JsString("not-an-integer")))
        )
        val rejectResult = Await.result(service.refresh(src.id, Some(rejectedRefresh), AuthenticatedUser(ownerA)), 5.seconds)
        rejectResult.isLeft shouldBe true

        val rowsAfterReject = await(ctx.withUserContext(ownerA.value)(
          sql"SELECT data FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        rowsAfterReject shouldBe Vector("[7]")
      } finally {
        typedSystem.terminate()
      }
    }

    // HEL-1077 tasks.md 5.9: exercise BOTH row-write routes' persistence under the app's actual
    // non-superuser role (`helio_app_test`, via this spec's `ctx`) -- `DataSourceRepository
    // .appendRows`/`replaceRows` call `ctx.withUserContext`, wired to `appDb` here exactly like
    // `newDatasetService` above, so this is a genuine non-superuser exercise, not merely a policy
    // existence check.
    "DataSourceService.appendRows runs as the app role and is RLS-scoped to its owner" in {
      cleanDb()
      val (repo, service, typedSystem) = newDatasetService()
      try {
        val createReq = StaticDataSourceRequest(
          name    = "RLS Append Base",
          `type`  = "static",
          columns = Vector(StaticColumnPayload("a", "string")),
          rows    = Vector(Vector(JsString("orig")))
        )
        val src = Await.result(service.createStatic(createReq, AuthenticatedUser(ownerA)), 5.seconds) match {
          case Right(s) => s
          case Left(e)  => fail(s"createStatic failed: $e")
        }

        val appended = Await.result(service.appendRows(src.id, Vector(Vector(JsString("new"))), AuthenticatedUser(ownerA)), 5.seconds)
        appended.isRight shouldBe true

        // ownerA (the app role) sees both rows; ownerB (also the app role, different identity)
        // sees none -- proving the write actually ran RLS-scoped, not on a bypassing pool.
        val rowsAsOwner = await(ctx.withUserContext(ownerA.value)(
          sql"SELECT data FROM dataset_rows WHERE data_source_id = ${src.id.value} ORDER BY seq".as[String]
        ))
        rowsAsOwner shouldBe Vector("[\"orig\"]", "[\"new\"]")
        val rowsAsOther = await(ctx.withUserContext(ownerB.value)(
          sql"SELECT data FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        rowsAsOther shouldBe empty

        // Confirm ownerB's own session context, run through the SAME service instance and
        // therefore the SAME non-superuser connection pool, cannot write into ownerA's rows at
        // all -- `findByIdOwned` (also RLS-scoped) returns None for ownerB, giving a 404-shaped
        // NotFound rather than a cross-tenant write succeeding.
        val crossOwnerAttempt = Await.result(service.appendRows(src.id, Vector(Vector(JsString("hijack"))), AuthenticatedUser(ownerB)), 5.seconds)
        crossOwnerAttempt.isLeft shouldBe true
      } finally {
        typedSystem.terminate()
      }
    }

    "DataSourceService.replaceRows runs as the app role and is RLS-scoped to its owner" in {
      cleanDb()
      val (repo, service, typedSystem) = newDatasetService()
      try {
        val createReq = StaticDataSourceRequest(
          name    = "RLS Replace Base",
          `type`  = "static",
          columns = Vector(StaticColumnPayload("a", "string")),
          rows    = Vector(Vector(JsString("orig")))
        )
        val src = Await.result(service.createStatic(createReq, AuthenticatedUser(ownerA)), 5.seconds) match {
          case Right(s) => s
          case Left(e)  => fail(s"createStatic failed: $e")
        }

        val replaced = Await.result(service.replaceRows(src.id, Vector(Vector(JsString("replaced"))), AuthenticatedUser(ownerA)), 5.seconds)
        replaced.isRight shouldBe true

        val rowsAsOwner = await(ctx.withUserContext(ownerA.value)(
          sql"SELECT data FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        rowsAsOwner shouldBe Vector("[\"replaced\"]")

        // ownerB cannot replace ownerA's rows -- RLS-scoped ACL check, not a bypassing pool.
        val crossOwnerAttempt = Await.result(service.replaceRows(src.id, Vector(Vector(JsString("hijack"))), AuthenticatedUser(ownerB)), 5.seconds)
        crossOwnerAttempt.isLeft shouldBe true
        val rowsStillOwnerA = await(ctx.withUserContext(ownerA.value)(
          sql"SELECT data FROM dataset_rows WHERE data_source_id = ${src.id.value}".as[String]
        ))
        rowsStillOwnerA shouldBe Vector("[\"replaced\"]")
      } finally {
        typedSystem.terminate()
      }
    }
  }
}
