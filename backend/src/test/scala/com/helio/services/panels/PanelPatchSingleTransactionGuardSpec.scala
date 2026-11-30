package com.helio.services.panels

import com.helio.testsupport.DashboardGrantFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import spray.json._

/** HEL-1889 D-5 GUARDs: `PATCH /api/panels/:id` collapses its title, appearance and config writes into one transaction.
 *  That is race-only only if a PATCH that is refused at config time already stores nothing today. Green on main. */
class PanelPatchSingleTransactionGuardSpec extends DashboardGrantFixture {

  private def patch(panel: String, body: String) = send(HttpMethods.PATCH, s"/api/panels/$panel", userA, Some(body))

  private def stored(panel: String) =
    queryStrings(s"SELECT title||'|'||appearance::text||'|'||coalesce(content,'-') FROM panels WHERE id='$panel'").head

  "PATCH /api/panels/:id" should {
    "refuse a valid title with a config the type rejects (400) and store neither" in {
      val s = seedDash()
      val before = stored(s.p1)
      val (code, body) = patch(s.p1, """{"title":"new title","config":{"content":123}}""")
      info(s"observed: $code $body; stored after = ${stored(s.p1)}")
      code.intValue shouldBe 400
      stored(s.p1) shouldBe before
    }

    "store title, appearance and config together and answer the updated panel" in {
      val s = seedDash()
      val (code, body) = patch(s.p1,
        """{"title":"new title","appearance":{"background":"#112233"},"config":{"content":"new content"}}""")
      withClue(body)(code.intValue shouldBe 200)
      val json = body.parseJson.asJsObject
      json.fields("title") shouldBe JsString("new title")
      json.fields("appearance").asJsObject.fields("background") shouldBe JsString("#112233")
      stored(s.p1) should (startWith("new title|") and endWith("|new content"))
    }
  }
}
