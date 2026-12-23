package com.helio.api.routes.pipelines

import com.helio.testsupport.{DraftPreviewApiFixture, RequestCpu, SameHashNames}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

/** HEL-2221: a draft preview refuses a step config, or a frame row, with more than 8 names of one hash code (400, no name quoted), accepts 8, and answers
 *  16,000 of them in a fraction of the CPU a hashed map of them costs. */
class DraftPreviewSameHashSpec extends DraftPreviewApiFixture {

  private val names9 = SameHashNames.sameHash(9)
  private val probe  = SameHashNames.sameHash(RequestCpu.Probe)
  private val Marker = "hash code"

  private def obj(names: Seq[String], value: JsValue): JsObject = RequestCpu.jsonObject(names.map(_ -> value))
  private def renameStep(names: Seq[String]) = stepJson("s1", "rename", jobj("renames" -> obj(names, jstr("x"))))

  private def refusedBody(res: Preview): Unit = {
    res.status shouldBe StatusCodes.BadRequest
    res.body should include(Marker)
    names9.foreach(n => res.body should not include n)
  }

  "a draft preview" should {
    "refuse nine same-hash rename keys in a step config and accept eight" in {
      val seed = seedPipeline()
      val root = rootOf("r", jobj("a" -> intCell(1)))
      refusedBody(preview(seed, userA, draftBody(Vector(root), Vector(renameStep(names9)))))
      preview(seed, userA, draftBody(Vector(root), Vector(renameStep(names9.take(8))))).status shouldBe StatusCodes.OK
    }

    "refuse 16,000 same-hash rename keys quickly" in {
      val seed = seedPipeline()
      val root = rootOf("r", jobj("a" -> intCell(1)))
      preview(seed, userA, draftBody(Vector(root), Vector(renameStep(SameHashNames.plain(RequestCpu.Probe))))).status shouldBe StatusCodes.OK // warm-up at the probe's size
      val (_, ms) = RequestCpu.best("draft preview step config, 16,000 same-hash keys") {
        refusedBody(preview(seed, userA, draftBody(Vector(root), Vector(renameStep(probe)))))
      }
      ms should be <= RequestCpu.BudgetMs
    }

    "refuse rows that are each under the limit but together hold nine same-hash keys, in one frame or across frames, and accept eight in all" in {
      val seed = seedPipeline()
      def oneKeyRows(names: Seq[String]): Seq[JsObject] = names.map(n => obj(Seq(n), intCell(1)))
      // Nine rows of one key each, in one root frame.
      refusedBody(preview(seed, userA, draftBody(Vector(rootOf("r", oneKeyRows(names9): _*)), Vector.empty)))
      preview(seed, userA, draftBody(Vector(rootOf("r", oneKeyRows(names9.take(8)): _*)), Vector.empty)).status shouldBe StatusCodes.OK
      // Five keys in the root and four in a lane frame: neither frame is over the limit, the request is.
      val lanes = "lanes" -> jobj("l" -> jobj("rows" -> jrows(obj(names9.drop(5), intCell(1)))))
      refusedBody(preview(seed, userA, draftBody(Vector(rootOf("r", obj(names9.take(5), intCell(1)))), Vector.empty, lanes)))
      // The same split across a root and a source.
      val sources = "sources" -> jobj("d" -> jobj("rows" -> jrows(obj(names9.drop(5), intCell(1))), "complete" -> JsBoolean(true)))
      refusedBody(preview(seed, userA, draftBody(Vector(rootOf("r", obj(names9.take(5), intCell(1)))), Vector.empty, sources)))
    }

    "refuse a frame row of nine same-hash keys, accept eight, and refuse 16,000 quickly" in {
      val seed  = seedPipeline()
      def frame(names: Seq[String]) = draftBody(Vector(rootOf("r", obj(names, intCell(1)))), Vector.empty)
      refusedBody(preview(seed, userA, frame(names9)))
      preview(seed, userA, frame(names9.take(8))).status shouldBe StatusCodes.OK
      preview(seed, userA, frame(SameHashNames.plain(RequestCpu.Probe))).status shouldBe StatusCodes.OK // warm-up at the probe's size
      val (_, ms) = RequestCpu.best("draft preview frame row, 16,000 same-hash keys") { refusedBody(preview(seed, userA, frame(probe))) }
      ms should be <= RequestCpu.BudgetMs
    }
  }
}
