package com.helio.api.routes.pipelines

import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, UserId}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, StoredSchemaRead, StoredSchemaSize}
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2238 task 2.2: the streamed projected read of a stored column list equals today's whole parse (`findByIdOwned`) for every shape the whole parse accepts,
 *  falls back (the precount says so) for a shape it cannot map, refuses a list that grew past its precount, and never shows another user's list. */
class StoredSchemaProjectedReadSpec extends PipelineApplyProposalSpecBase {

  override protected val userId = "00000000-0000-0000-0000-00000000238d"

  private lazy val repo  = new DataSourceRepository(systemDb)(system.dispatcher)
  private def owner      = AuthenticatedUser(UserId(userId))
  private def stranger   = AuthenticatedUser(UserId(otherId))

  private def seed(schemaJson: String, ownerId: String = userId): DataSourceId = {
    val id = UUID.randomUUID().toString
    Await.result(
      systemDb.withSystemContext(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
               VALUES ($id::uuid, 'projected', 'dataset', '{"columns":[],"rows":[]}'::jsonb, $ownerId::uuid, now(), now(), $schemaJson::jsonb)"""
      ),
      30.seconds
    )
    DataSourceId(id)
  }

  private def whole(id: DataSourceId): Vector[SchemaField] = Await.result(repo.findByIdOwned(id, owner), 30.seconds).get.inferredSchema
  private def size(id: DataSourceId): StoredSchemaSize     = Await.result(repo.storedSchemaSizeOwned(id, owner), 30.seconds).get
  private def projected(id: DataSourceId, s: StoredSchemaSize): Option[StoredSchemaRead] =
    Await.result(repo.readStoredSchemaProjectedOwned(id, owner, s.columns, s.nameChars), 30.seconds)

  "the projected read of a stored column list" should {
    "equal the whole parse: legacy and unknown types, every nullable form, odd names, an empty list" in {
      val id = seed(
        """[{"name":"a","type":"integer","nullable":true},{"name":"b","type":"string","nullable":false},{"name":"c","type":"integer"},
          | {"name":"d","type":"Number"},{"name":"e","type":"no-such-type","nullable":true},{"name":"f","type":"string","nullable":"yes"},
          | {"name":"quote \" and \\ and ünï ✓","type":"boolean","nullable":null,"extra":[1,2]},{"name":"","type":"float"}]""".stripMargin
      )
      val s = size(id)
      s shouldBe StoredSchemaSize(shapeOk = true, columns = 8, nameChars = "abcdef".length + "quote \" and \\ and ünï ✓".length)
      projected(id, s) shouldBe Some(StoredSchemaRead.Fields(whole(id)))
      whole(id).map(_.`type`) should contain("string") // the unrecognised type was read as string, the same fallback as the whole parse
      val empty = seed("[]")
      projected(empty, size(empty)) shouldBe Some(StoredSchemaRead.Fields(Vector.empty))
    }

    "count a name outside the Basic Multilingual Plane in the unit the read compares in, so an unchanged list is never found grown (final-gate CR1)" in {
      val id = seed("""[{"name":"score 😀","type":"integer"},{"name":"plain","type":"string"}]""")
      val s  = size(id)
      s.columns shouldBe 2
      s.nameChars shouldBe "score 😀plain".length.toLong // UTF-16 units (13), the memory a JVM string holds, not Postgres's 12 code points
      projected(id, s) shouldBe Some(StoredSchemaRead.Fields(whole(id)))
    }

    "keep the order of a list of 5,000 entries" in {
      val id = seed(Vector.tabulate(5000)(i => s"""{"name":"n${"%05d".format(i)}","type":"integer"}""").mkString("[", ",", "]"))
      projected(id, size(id)) shouldBe Some(StoredSchemaRead.Fields(whole(id)))
    }

    "be reported as not mappable by the precount for a shape the whole parse cannot read, which fails as it does today" in {
      Seq("""{"name":"a","type":"integer"}""", """[{"name":"a"}]""", """[{"name":"a","type":3}]""", """["a"]""").foreach { bad =>
        val id = seed(bad)
        size(id) shouldBe StoredSchemaSize(shapeOk = false, columns = 0, nameChars = 0)
        an[Exception] should be thrownBy whole(id)
      }
    }

    "stop and say so when the list is wider than its precount" in {
      val id = seed("""[{"name":"a","type":"integer"},{"name":"b","type":"integer"},{"name":"c","type":"integer"}]""")
      Await.result(repo.readStoredSchemaProjectedOwned(id, owner, 2, 100L), 30.seconds) shouldBe Some(StoredSchemaRead.Grew)
      Await.result(repo.readStoredSchemaProjectedOwned(id, owner, 3, 2L), 30.seconds) shouldBe Some(StoredSchemaRead.Grew) // too many name characters
    }

    "read nothing of a source the caller does not own or that does not exist" in {
      val id = seed("""[{"name":"a","type":"integer"}]""")
      Await.result(repo.storedSchemaSizeOwned(id, stranger), 30.seconds) shouldBe None
      Await.result(repo.readStoredSchemaProjectedOwned(id, stranger, 1, 1L), 30.seconds) shouldBe None
      Await.result(repo.findByIdOwnedWithoutSchema(id, stranger), 30.seconds) shouldBe None
      Await.result(repo.storedSchemaSizeOwned(DataSourceId(UUID.randomUUID().toString), owner), 30.seconds) shouldBe None
    }

    "give the schema-free owned read an empty column list for a source that has one" in {
      val id = seed("""[{"name":"a","type":"integer"}]""")
      Await.result(repo.findByIdOwnedWithoutSchema(id, owner), 30.seconds).map(ds => (ds.name, ds.inferredSchema)) shouldBe Some(("projected", Vector.empty))
    }
  }
}
