package com.helio.api.account

import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testsupport.AccountDeletionHarness
import org.apache.pekko.http.scaladsl.model.{HttpMethod, HttpMethods, HttpRequest}
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken, RawHeader}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-562 task 4.2: what others still hold, a connected app, a webhook address and a share link, works before the request
 *  and is refused by USE after it. */
class AccountDeletionCredentialUseSpec extends AccountDeletionHarness {

  override protected def featureFlagsFor: FeatureFlagResolver =
    FeatureFlagResolver.build(FeatureFlags.all, Some("webhookSource=free"), log = FeatureFlagLog.Silent)

  private def answer(request: HttpRequest): (Int, String) = request ~> routes ~> check(status.intValue -> responseAs[String])

  private def post(path: String, session: String, body: String): JsObject = {
    val (code, text) = answer(browser(HttpMethods.POST, path, session, Some(body)))
    withClue(s"$path: $text ")(code should (be >= 200 and be < 300))
    text.parseJson.asJsObject
  }

  private def field(o: JsObject, name: String): String = o.fields(name).convertTo[String]

  "After the deletion request" should {

    "refuse the connected app, the webhook address and the share link that worked before" in {
      val user = register("holder")

      val pat  = "helio_pat_" + UUID.randomUUID().toString.replace("-", "")
      val hash = TokenHashing.sha256Hex(pat)
      run(sqlu"INSERT INTO api_tokens (id, user_id, token_hash, name) VALUES (gen_random_uuid(), ${user.id}::uuid, $hash, 'app')")
      def app(method: HttpMethod, path: String, body: String): HttpRequest =
        HttpRequest(method, path).addHeader(Authorization(OAuth2BearerToken(pat))).withEntity(json(body))
      val client = "c" * 64
      val (created, family) = answer(app(HttpMethods.POST, "/api/mcp-refresh-families",
        s"""{"clientIdHash":"$client","resource":"https://mcp.example/mcp","jtiHash":"${"a" * 64}"}"""))
      withClue(family)(created shouldBe 201)
      val familyId = field(family.parseJson.asJsObject, "familyId")
      def rotate(from: String, to: String) = app(HttpMethods.POST, s"/api/mcp-refresh-families/$familyId/rotate",
        s"""{"clientIdHash":"$client","resource":"https://mcp.example/mcp","presentedJtiHash":"${from * 64}","nextJtiHash":"${to * 64}"}""")
      answer(rotate("a", "b"))._1 shouldBe 200

      val made   = post("/api/sources", user.session, """{"type":"webhook","name":"hook","config":{}}""")
      val source = field(made.fields("source").asJsObject, "id")
      val ingest = field(post(s"/api/data-sources/$source/ingest-token", user.session, "{}"), "token")
      def deliver = HttpRequest(HttpMethods.POST, s"/api/ingest/webhook/$source")
        .addHeader(Authorization(OAuth2BearerToken(ingest))).withEntity(json("""{"a":1}"""))
      val (delivered, why) = answer(deliver)
      withClue(why)(delivered should (be >= 200 and be < 300))

      val board = field(post("/api/dashboards", user.session, """{"name":"shared"}"""), "id")
      val link  = field(post(s"/api/dashboards/$board/share-tokens", user.session, "{}"), "token")
      def visit = HttpRequest(HttpMethods.GET, s"/api/dashboards/$board/panels").addHeader(RawHeader("X-Share-Token", link))
      answer(visit)._1 shouldBe 200

      val _ = answer(browser(HttpMethods.POST, "/api/account/deletion", user.session, Some(s"""{"password":"${user.password}"}""")))
      count(s"account_deletions WHERE user_id = '${user.id}'") shouldBe 1

      answer(rotate("b", "c"))._1 shouldBe 401
      answer(deliver)._1 shouldBe 401
      answer(visit)._1 should (be(401) or be(403) or be(404))
    }
  }
}
