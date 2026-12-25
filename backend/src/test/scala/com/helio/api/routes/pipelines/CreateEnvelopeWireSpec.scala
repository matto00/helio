package com.helio.api.routes.pipelines

import com.helio.domain.model.UserId
import com.helio.testsupport.CreateEnvelopeAssertions
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import java.util.UUID

/** HEL-2240: the raw wire body of a REST or SQL create through the production routes carries the column list once, and an apply answer (which
 *  reads the same envelope in process) still carries its sources' lists. BigQuery, GCS and S3 are pinned beside their stubs. */
class CreateEnvelopeWireSpec extends PipelineApplyProposalSpecBase with CreateEnvelopeAssertions {

  private def connector(): String = await(
    connectorRepo.create(ownerId = UserId(userId), name = s"once-conn-${UUID.randomUUID()}", kind = "rest_api", baseUrl = RestSuccessUrl,
      config = """{"authType":"none"}""", credentialPlaintext = "", credentialName = "cred")
  ).id.value

  private def create(body: String) = Post("/api/sources", json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  "POST /api/sources" should {
    "answer a REST create with the column list once" in {
      create(s"""{"name":"once-rest","type":"rest_api","config":{"connectorId":"${connector()}"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
        assertListOnce(responseAs[String], responseEntity, Seq("name", "score"))
      }
    }

    "answer a SQL create with the column list once" in {
      val body = s"""{"name":"once-sql","type":"sql","config":{"dialect":"postgresql","host":"localhost","port":$sqlPort,"database":"postgres",
                    |"user":"postgres","password":"postgres","query":"SELECT 1 AS one","tlsMode":"insecure"}}""".stripMargin
      create(body) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        assertListOnce(responseAs[String], responseEntity, Seq("one"))
      }
    }

    // GUARD: the list kept on an envelope without `inferredSchema` is the source's own, which a failed first read leaves empty.
    "answer a create whose first read fails with no list at all (guard)" in {
      create(s"""{"name":"once-fail","type":"rest_api","config":{"connectorId":"${connector()}","endpoint":"/fail"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
        assertNoList(responseAs[String])
      }
    }
  }

  // GUARD: apply reads the create envelope in process and its `sources[]` carry each list once, so they must not lose it.
  "an apply-proposal answer" should {
    "still carry its sources' columns in inferredSchema (guard)" in {
      val body = s"""{"pipelineName":"Once Apply","roots":[{"type":"rest_api","name":"Inline","config":{"url":"$RestSuccessUrl"}}],"steps":[]}"""
      apply(body) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val source = responseAs[String].parseJson.asJsObject.fields("sources").asInstanceOf[JsArray].elements.head.asJsObject
        source.fields("inferredSchema").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("name")) shouldBe
          Vector(JsString("name"), JsString("score"))
      }
    }
  }
}
