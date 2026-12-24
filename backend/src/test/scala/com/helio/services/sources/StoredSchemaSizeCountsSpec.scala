package com.helio.services.sources

import com.helio.api.routes.pipelines.PipelineApplyProposalSpecBase
import com.helio.domain.model.DataSourceId
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import slick.jdbc.PostgresProfile.api._

import java.util.UUID

/** HEL-2239: the counts of the stored-list precount (shape, entries, name characters in UTF-16 units), written out for the documents where the three
 *  could disagree. The statement expands each list once; these are the values the earlier, repeated expansions gave. */
class StoredSchemaSizeCountsSpec extends PipelineApplyProposalSpecBase {

  override protected val userId = "00000000-0000-0000-0000-00000000239a"

  private lazy val repo = new DataSourceRepository(systemDb)

  private def counted(document: String): (Boolean, Int, Long) = {
    val id = UUID.randomUUID().toString
    await(systemDb.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
             VALUES ($id, 'counted', 'dataset', '{}'::jsonb, $userId::uuid, now(), now(), $document::jsonb)"""
    ))
    val size = await(repo.storedSchemaSizes(Set(DataSourceId(id)), SchemaScope.Internal))(DataSourceId(id))
    (size.shapeOk, size.columns, size.nameChars)
  }

  "the precount" should {
    Seq(
      "an empty array"                -> ("[]" -> ((true, 0, 0L))),
      "a string"                      -> ("\"x\"" -> ((false, 0, 0L))),
      "an object"                     -> ("{}" -> ((false, 0, 0L))),
      "a number in the array"         -> ("[1]" -> ((false, 0, 0L))),
      "a null in the array"           -> ("[null]" -> ((false, 0, 0L))),
      "an entry without a type"       -> ("""[{"name":"a"}]""" -> ((false, 0, 0L))),
      "a numeric name"                -> ("""[{"name":1,"type":"string"}]""" -> ((false, 0, 0L))),
      "one bad entry among good ones" -> ("""[{"name":"a","type":"string"},{"type":"string"}]""" -> ((false, 0, 0L))),
      "names outside ASCII and the BMP" -> ("""[{"name":"a😀","type":"string"},{"name":"ü","type":"string","nullable":false},{"name":"","type":"x"}]""" -> ((true, 3, 4L)))
    ).foreach { case (label, (document, expected)) =>
      s"count $label" in {
        counted(document) shouldBe expected
      }
    }
  }
}
