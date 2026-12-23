package com.helio.api.routes.pipelines

import org.apache.pekko.http.scaladsl.model.StatusCodes
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2238 final gate CR1: a stored column name outside the Basic Multilingual Plane (an emoji) is one code point in Postgres and two UTF-16 units in Java. The
 *  precount and the projected read must count the same unit, or the read finds its list "grown" and answers a false, permanent busy 503 where main answers 201. */
class StoredRootAstralNameSpec extends PipelineApplyProposalSpecBase {

  override protected val userId = "00000000-0000-0000-0000-00000000238e"

  private def seedAstral(): String = {
    val id = UUID.randomUUID().toString
    Await.result(
      systemDb.withSystemContext(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
               VALUES ($id::uuid, 'astral', 'dataset', '{"columns":[{"name":"name","type":"string"}],"rows":[["seed"]]}'::jsonb, $userId::uuid, now(), now(),
                       '[{"name":"score 😀","type":"integer"},{"name":"plain","type":"string"}]'::jsonb)"""
      ),
      30.seconds
    )
    id
  }

  "POST /api/pipelines with an Output over a root whose stored column name holds an emoji" should {
    "answer 201, as main does, not a false busy 503" in {
      val id = seedAstral()
      Post("/api/pipelines", json(s"""{"name":"astral","roots":[{"sourceId":"$id","clientId":"r0"}],"outputs":[{"kind":"table","name":"Out","rootClientId":"r0"}]}"""))
        .addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.Created)
      }
    }
  }
}
