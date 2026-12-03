package com.helio.api.protocols.patchsets

import com.helio.api.protocols.sources.UpdateDataSourceRequest
import com.helio.domain.json.CuratedDecode
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-1907 (design.md D1): a refinement patch-set's dataSource update stays name-only. `PATCH /api/data-sources/:id` now accepts `config`, so
 *  without this refusal a model-authored patch-set could carry a config edit the route would never have been asked to apply: today an extra key
 *  is silently dropped, which would let the decode and the route disagree about what a patch means. */
class PatchSetDataSourceNameOnlySpec extends AnyWordSpec with Matchers with PatchSetProtocol {

  private def edit(patch: JsObject): JsObject =
    JsObject(
      "target" -> JsObject("kind" -> JsString("dataSource"), "id" -> JsString("ds-1")),
      "op"     -> JsString("update"),
      "patch"  -> patch
    )

  "a dataSource update edit" should {
    "still decode a name-only patch" in {
      edit(JsObject("name" -> JsString("renamed"))).convertTo[Edit].dataSourcePatch shouldBe Some(UpdateDataSourceRequest(Some("renamed")))
    }

    "refuse a config key with a curated decode error that names it" in {
      val ex = the[DeserializationException] thrownBy edit(JsObject("name" -> JsString("x"), "config" -> JsObject("rowCap" -> JsNumber(5)))).convertTo[Edit]
      ex.getMessage should include("config")
      CuratedDecode.isCurated(ex) shouldBe true
    }

    "refuse any other extra key as a whole" in {
      val ex = the[DeserializationException] thrownBy edit(JsObject("name" -> JsString("x"), "somethingElse" -> JsTrue)).convertTo[Edit]
      CuratedDecode.isCurated(ex) shouldBe true
      ex.getMessage should not include "somethingElse"
    }

    "refuse a config-only patch" in {
      a[DeserializationException] should be thrownBy edit(JsObject("config" -> JsObject("rowCap" -> JsNumber(5)))).convertTo[Edit]
    }
  }
}
