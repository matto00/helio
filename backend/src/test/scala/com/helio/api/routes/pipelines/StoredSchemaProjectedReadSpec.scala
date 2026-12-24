package com.helio.api.routes.pipelines

import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, UserId}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope, StoredSchemaRead, StoredSchemaSize}
import com.helio.testsupport.StoredColumns
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2238 task 2.2, HEL-2239 D2: the set-based size and streamed projected read of stored column lists equal the whole parse (the column mapper) for every
 *  shape it accepts, say which shapes they cannot map, refuse a list that grew past its precount, and keep each scope's view. */
class StoredSchemaProjectedReadSpec extends PipelineApplyProposalSpecBase {

  override protected val userId = "00000000-0000-0000-0000-00000000238d"

  private lazy val repo  = new DataSourceRepository(systemDb)(system.dispatcher)
  private def owner      = SchemaScope.Owned(AuthenticatedUser(UserId(userId)))
  private def stranger   = SchemaScope.Owned(AuthenticatedUser(UserId(otherId)))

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

  private def whole(id: DataSourceId): Vector[SchemaField] = Await.result(StoredColumns.of(repo, id)(system.dispatcher), 30.seconds)
  private def sizes(scope: SchemaScope, ids: DataSourceId*): Map[DataSourceId, StoredSchemaSize] = Await.result(repo.storedSchemaSizes(ids.toSet, scope), 30.seconds)
  private def size(id: DataSourceId): StoredSchemaSize = sizes(owner, id)(id)
  private def read(scope: SchemaScope, limits: Map[DataSourceId, StoredSchemaSize]): StoredSchemaRead = Await.result(repo.readStoredSchemas(scope, limits), 30.seconds)
  private def projected(id: DataSourceId): StoredSchemaRead = read(owner, Map(id -> size(id)))
  private def lists(entries: (DataSourceId, Vector[SchemaField])*): StoredSchemaRead = StoredSchemaRead.Lists(entries.toMap)

  "the projected read of stored column lists" should {
    "equal the whole parse: legacy and unknown types, every nullable form, odd names, an empty list" in {
      val id = seed(
        """[{"name":"a","type":"integer","nullable":true},{"name":"b","type":"string","nullable":false},{"name":"c","type":"integer"},
          | {"name":"d","type":"Number"},{"name":"e","type":"no-such-type","nullable":true},{"name":"f","type":"string","nullable":"yes"},
          | {"name":"quote \" and \\ and ünï ✓","type":"boolean","nullable":null,"extra":[1,2]},{"name":"","type":"float"}]""".stripMargin
      )
      size(id).copy(version = "") shouldBe StoredSchemaSize(shapeOk = true, columns = 8, nameChars = "abcdef".length + "quote \" and \\ and ünï ✓".length)
      projected(id) shouldBe lists(id -> whole(id))
      whole(id).map(_.`type`) should contain("string") // the unrecognised type was read as string, the same fallback as the whole parse
      val empty = seed("[]")
      projected(empty) shouldBe lists(empty -> Vector.empty)
    }

    "count a name outside the Basic Multilingual Plane in the unit the read compares in, so an unchanged list is never found grown (final-gate CR1)" in {
      val id = seed("""[{"name":"score 😀","type":"integer"},{"name":"plain","type":"string"},{"name":"é😀é","type":"string"}]""")
      size(id).columns shouldBe 3
      size(id).nameChars shouldBe "score 😀plainé😀é".length.toLong // UTF-16 units, the memory a JVM string holds, not Postgres's code points
      projected(id) shouldBe lists(id -> whole(id))
    }

    "keep the order of a list of 5,000 entries" in {
      val id = seed(Vector.tabulate(5000)(i => s"""{"name":"n${"%05d".format(i)}","type":"integer"}""").mkString("[", ",", "]"))
      projected(id) shouldBe lists(id -> whole(id))
    }

    "read several sources in one call, each with its own entries" in {
      val a = seed("""[{"name":"a1","type":"integer"},{"name":"a2","type":"string"}]""")
      val b = seed("[]")
      val c = seed("""[{"name":"c1","type":"boolean","nullable":true}]""")
      val s = sizes(owner, a, b, c)
      s.keySet shouldBe Set(a, b, c)
      read(owner, s) shouldBe lists(a -> whole(a), b -> Vector.empty, c -> whole(c))
    }

    "keep each scope's view: the owner predicate for Owned and OwnedBy, none for Internal" in {
      val mine   = seed("""[{"name":"mine","type":"integer"}]""")
      val theirs = seed("""[{"name":"theirs","type":"integer"}]""", otherId)
      val one    = StoredSchemaSize(shapeOk = true, columns = 1, nameChars = 10)
      sizes(owner, mine, theirs).keySet shouldBe Set(mine)
      sizes(stranger, mine, theirs).keySet shouldBe Set(theirs)
      sizes(SchemaScope.OwnedBy(UserId(otherId)), mine, theirs).keySet shouldBe Set(theirs)
      sizes(SchemaScope.Internal, mine, theirs).keySet shouldBe Set(mine, theirs)
      read(owner, Map(mine -> one, theirs -> one)) shouldBe lists(mine -> whole(mine))
      read(SchemaScope.OwnedBy(UserId(userId)), Map(theirs -> one)) shouldBe lists()
      read(SchemaScope.Internal, Map(mine -> one, theirs -> one)) shouldBe lists(mine -> whole(mine), theirs -> whole(theirs))
    }

    "be reported as not mappable by the precount for a shape the whole parse cannot read, which fails as it does today" in {
      Seq("""{"name":"a","type":"integer"}""", """[{"name":"a"}]""", """[{"name":"a","type":3}]""", """["a"]""").foreach { bad =>
        val id = seed(bad)
        size(id).copy(version = "") shouldBe StoredSchemaSize(shapeOk = false, columns = 0, nameChars = 0)
        an[Exception] should be thrownBy whole(id)
      }
    }

    "stop and say so when a list is wider than its precount" in {
      val small = seed("""[{"name":"z","type":"integer"}]""")
      val id    = seed("""[{"name":"a","type":"integer"},{"name":"b","type":"integer"},{"name":"c","type":"integer"}]""")
      read(owner, Map(id -> StoredSchemaSize(shapeOk = true, 2, 100L))) shouldBe StoredSchemaRead.Grew
      read(owner, Map(id -> StoredSchemaSize(shapeOk = true, 3, 2L))) shouldBe StoredSchemaRead.Grew // too many name characters
      read(owner, Map(small -> size(small), id -> StoredSchemaSize(shapeOk = true, 2, 100L))) shouldBe StoredSchemaRead.Grew
    }

    "read nothing of a source that does not exist, or of no ids" in {
      sizes(owner, DataSourceId(UUID.randomUUID().toString)) shouldBe Map.empty
      sizes(owner) shouldBe Map.empty
      read(owner, Map.empty) shouldBe lists()
    }

    "give a whole-row read no column list for a source that has one" in {
      val id = seed("""[{"name":"a","type":"integer"}]""")
      val user = AuthenticatedUser(UserId(userId))
      Await.result(repo.findByIdOwned(id, user), 30.seconds).map(ds => (ds.name, ds.inferredSchema)) shouldBe Some(("projected", Vector.empty))
      Await.result(repo.findByIdOwned(id, AuthenticatedUser(UserId(otherId))), 30.seconds) shouldBe None
    }
  }
}
