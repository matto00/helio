package com.helio.infrastructure.persistence.sources

import com.helio.infrastructure.persistence.sources.{DataSourceRepository, DataSourceUpdateRefusal}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import spray.json.DefaultJsonProtocol._
import spray.json._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

class DataSourceRepositorySpec extends AnyWordSpec with Matchers with DataSourceRepositorySupport {

  private def newSource(name: String = "Test Source", ownerId: UserId = owner1): DataSource = {
    val now = Instant.now()
    RestSource(
      id        = DataSourceId(UUID.randomUUID().toString),
      name      = name,
      ownerId   = ownerId,
      createdAt = now,
      updatedAt = now,
      config    = RestApiConfig(connectorId = "conn-1", endpoint = "https://example.test", method = "GET")
    )
  }

  "DataSourceRepository" should {

    "insert and findByIdInternal returns the same record" in {
      cleanDb()
      val source = newSource()
      await(repo.insert(source, user1))
      val found = await(repo.findByIdInternal(source.id))
      found shouldBe defined
      found.get.id      shouldBe source.id
      found.get.name    shouldBe source.name
      found.get.kind    shouldBe source.kind
      found.get.ownerId shouldBe owner1
      found.get         shouldBe a [RestSource]
    }

    "findAll returns only records owned by the given user" in {
      cleanDb()
      val a = newSource("Source A", owner1)
      val b = newSource("Source B", owner1)
      val c = newSource("Source C", owner2)
      await(repo.insert(a, user1))
      await(repo.insert(b, user1))
      await(repo.insert(c, user2))
      val forOwner1 = await(repo.findAll(owner1, Page.Default))
      forOwner1.items.map(_.id) should contain allOf (a.id, b.id)
      forOwner1.items.map(_.id) should not contain c.id
      val forOwner2 = await(repo.findAll(owner2, Page.Default))
      forOwner2.items.map(_.id) should contain only c.id
    }

    "findByIdInternal returns None for unknown id" in {
      cleanDb()
      val result = await(repo.findByIdInternal(DataSourceId(UUID.randomUUID().toString)))
      result shouldBe None
    }

    "findByIdOwned returns None for wrong owner (owner-scoped; cross-user isolation)" in {
      cleanDb()
      val source = newSource(ownerId = owner1)
      await(repo.insert(source, user1))
      // owner2 cannot see owner1's source via findAll
      val forOwner2 = await(repo.findAll(owner2, Page.Default))
      forOwner2.items.map(_.id) should not contain source.id
    }

    // ── HEL-265 CS2: findByIdOwned seed for cross-source ACL ────────────────
    //
    // Introduced to gate `PipelineRepository.create`'s source binding. CS3
    // broadens adoption across the DataSource / Source service surface.

    "findByIdOwned returns the row for the owner" in {
      cleanDb()
      val source = newSource(ownerId = owner1)
      await(repo.insert(source, user1))
      val found = await(repo.findByIdOwned(source.id, user1))
      found shouldBe defined
      found.get.id shouldBe source.id
    }

    "findByIdOwned returns None for a non-owner" in {
      cleanDb()
      val source = newSource(ownerId = owner1)
      await(repo.insert(source, user1))
      await(repo.findByIdOwned(source.id, user2)) shouldBe None
    }

    "findByIdOwned returns None for an unknown id" in {
      cleanDb()
      await(repo.findByIdOwned(
        DataSourceId(UUID.randomUUID().toString),
        user1
      )) shouldBe None
    }

    "delete returns true and removes the record" in {
      cleanDb()
      val source = newSource()
      await(repo.insert(source, user1))
      val deleted = await(repo.delete(source.id, user1))
      deleted shouldBe true
      await(repo.findByIdInternal(source.id)) shouldBe None
    }

    "delete returns false for unknown id" in {
      cleanDb()
      val result = await(repo.delete(DataSourceId(UUID.randomUUID().toString), user1))
      result shouldBe false
    }

    "update returns the updated entity" in {
      cleanDb()
      val source = newSource("Original")
      await(repo.insert(source, user1))
      val updated = source.asInstanceOf[RestSource].copy(name = "Renamed", updatedAt = Instant.now())
      val result  = await(repo.update(updated, user1))
      result.toOption.map(_.name) shouldBe Some("Renamed")
    }

    "update returns NotFound for unknown id" in {
      cleanDb()
      val source = newSource().asInstanceOf[RestSource].copy(id = DataSourceId(UUID.randomUUID().toString))
      val result = await(repo.update(source, user1))
      result shouldBe Left(DataSourceUpdateRefusal.NotFound)
    }

    "round-trips each ADT subtype through insert + findById" in {
      cleanDb()
      val now      = Instant.now()
      val csv      = CsvSource(DataSourceId(UUID.randomUUID().toString), "csv-src", owner1, now, now,
                                CsvSourceConfig("uploads/test.csv"))
      val rest     = RestSource(DataSourceId(UUID.randomUUID().toString), "rest-src", owner1, now, now,
                                 RestApiConfig(connectorId = "conn-2", endpoint = "https://api.example/test", method = "POST"))
      val sql      = SqlSource(DataSourceId(UUID.randomUUID().toString), "sql-src", owner1, now, now,
                                SqlSourceConfig("postgresql", "host", 5432, "db", "u", "p", "SELECT 1"))
      val static   = DatasetSource(DataSourceId(UUID.randomUUID().toString), "static-src", owner1, now, now)

      await(repo.insert(csv, user1))
      await(repo.insert(rest, user1))
      await(repo.insert(sql, user1))
      await(repo.insert(static, user1))

      await(repo.findByIdInternal(csv.id)).get    shouldBe a [CsvSource]
      await(repo.findByIdInternal(rest.id)).get   shouldBe a [RestSource]
      await(repo.findByIdInternal(sql.id)).get    shouldBe a [SqlSource]
      await(repo.findByIdInternal(static.id)).get shouldBe a [DatasetSource]

      val csvRound = await(repo.findByIdInternal(csv.id)).get.asInstanceOf[CsvSource]
      csvRound.config.path shouldBe "uploads/test.csv"
      val sqlRound = await(repo.findByIdInternal(sql.id)).get.asInstanceOf[SqlSource]
      sqlRound.config.query    shouldBe "SELECT 1"
      sqlRound.config.dialect  shouldBe "postgresql"
      val restRound = await(repo.findByIdInternal(rest.id)).get.asInstanceOf[RestSource]
      restRound.config.connectorId shouldBe "conn-2"
      restRound.config.endpoint    shouldBe "https://api.example/test"
      restRound.config.method      shouldBe "POST"
    }

    // HEL-1074 tasks.md 2.3: round-trip a DatasetSource through insert/read with the new stored
    // value -- `domainToRow` writes "dataset" (design.md Decision 6), `rowToDomain` maps it back
    // to `DatasetSource`, and the raw `source_type` column really is "dataset", not "static".
    "insert writes 'dataset' as the stored source_type for a DatasetSource, and rowToDomain maps it back" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._
      val now    = Instant.now()
      val source = DatasetSource(DataSourceId(UUID.randomUUID().toString), "dataset-src", owner1, now, now)
      await(repo.insert(source, user1))

      val storedType = await(db.run(sql"SELECT source_type FROM data_sources WHERE id = ${source.id.value}".as[String].head))
      storedType shouldBe "dataset"

      val found = await(repo.findByIdInternal(source.id))
      found.get shouldBe a [DatasetSource]
    }

    // HEL-1074 design.md Decision 7 / tasks.md 3.5-3.6: `insertDatasetSource` / `replaceDatasetRows`
    // / `readDatasetRows` round-trip the `{columns, rows}` shape through `dataset_schema` +
    // `dataset_rows`, positionally (not object-keyed).
    "insertDatasetSource + readDatasetRows round-trips columns and rows positionally" in {
      cleanDb()
      import spray.json._
      val now     = Instant.now()
      val source  = DatasetSource(DataSourceId(UUID.randomUUID().toString), "ds-1", owner1, now, now)
      val inferredSchema = Vector(SchemaField("a", "string"), SchemaField("b", "integer"))
      val declared = Vector(
        DatasetFieldDeclaration("a", DataFieldType.StringType),
        DatasetFieldDeclaration("b", DataFieldType.IntegerType)
      )
      val rows    = Vector(Vector(JsString("x"), JsNumber(1)), Vector(JsString("y"), JsNumber(2)))

      await(repo.insertDatasetSource(source, declared, rows, inferredSchema, user1))

      val readBack = await(repo.readDatasetRows(source.id))
      readBack shouldBe defined
      readBack.get.fields("columns") shouldBe declared.toJson
      readBack.get.fields("rows")    shouldBe JsArray(rows.map(JsArray(_)))
    }

    // HEL-1077 design.md D1 (round-2): `replaceDatasetRows` was restructured into `replaceRows`,
    // taking `declaration: Option[...]` (`Some` = refresh's write-this-schema semantics) and
    // returning `Future[Option[Either[String, (DataSource, Vector[DatasetRowRow])]]]` -- these
    // callers are updated for the rename/signature, not just renamed in place.
    "replaceRows(declaration = Some(...)) deletes the old rows and inserts the new ones, updating dataset_schema too" in {
      cleanDb()
      import spray.json._
      val now      = Instant.now()
      val source   = DatasetSource(DataSourceId(UUID.randomUUID().toString), "ds-2", owner1, now, now)
      val schema1  = Vector(SchemaField("a", "string"))
      val declared1 = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val rows1    = Vector(Vector(JsString("old")))
      await(repo.insertDatasetSource(source, declared1, rows1, schema1, user1))

      val declared2 = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType), DatasetFieldDeclaration("b", DataFieldType.BooleanType))
      val rows2    = Vector(Vector(JsString("new"), JsBoolean(true)))
      val updated  = await(repo.replaceRows(source.id, Some(declared2), rows2, 500, Instant.now(), user1))
      updated shouldBe defined
      updated.get shouldBe a [Right[_, _]]

      val readBack = await(repo.readDatasetRows(source.id))
      readBack.get.fields("columns") shouldBe declared2.toJson
      readBack.get.fields("rows")    shouldBe JsArray(rows2.map(JsArray(_)))
    }

    // HEL-1074 (skeptic-final-1.md non-blocking note): the old `updateStaticPayload` returned
    // `None` for a source deleted mid-refresh, failing loudly; `replaceRows` must preserve
    // that same "not found" signal now that it also returns Option[...].
    "replaceRows returns None for a nonexistent data source id" in {
      cleanDb()
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      val result  = await(repo.replaceRows(DataSourceId(UUID.randomUUID().toString), Some(declared), Vector.empty, 500, Instant.now(), user1))
      result shouldBe None
    }

    "readDatasetRows returns Some with an empty rows array for a dataset source with zero rows" in {
      cleanDb()
      import spray.json._
      val now    = Instant.now()
      val source = DatasetSource(DataSourceId(UUID.randomUUID().toString), "ds-empty", owner1, now, now)
      val schema = Vector(SchemaField("a", "string"))
      val declared = Vector(DatasetFieldDeclaration("a", DataFieldType.StringType))
      await(repo.insertDatasetSource(source, declared, Vector.empty, schema, user1))

      val readBack = await(repo.readDatasetRows(source.id))
      readBack shouldBe defined
      readBack.get.fields("columns") shouldBe declared.toJson
      readBack.get.fields("rows")    shouldBe JsArray.empty
    }

    "readDatasetRows returns None for a nonexistent data source id" in {
      cleanDb()
      val readBack = await(repo.readDatasetRows(DataSourceId(UUID.randomUUID().toString)))
      readBack shouldBe None
    }
  }
}
