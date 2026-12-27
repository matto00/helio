package com.helio.services.patchsets

import com.helio.api.protocols.patchsets.PatchSet
import com.helio.domain.model._
import spray.json._

/** HEL-2270: a patch set that created a dataset with a `1e150` default undoes like any other. The default is 151 characters as
 *  `jsonb` writes it, so the journal and the later-work comparison both read a number past spray's default limit. */
class PatchSetUndoLongDefaultSpec extends PatchSetUndoInlineDatasetLaterWorkSupport {

  private val Columns = """[{"name":"value","type":"float","default":1e150}]"""

  private def set(json: String): PatchSet = json.parseJson.convertTo[PatchSet]

  private def appliedThenUndone(json: String): Unit = {
    val response = await(appApply.apply(set(json), owner)).getOrElse(fail("apply refused"))
    response.failure shouldBe None
    val undone = await(appUndo.undo(PatchSetApplicationId(response.applicationId.get), owner))
    undone.isRight shouldBe true
  }

  "undo" should {
    "succeed for a dataset create with a long default" in {
      appliedThenUndone(
        s"""{"edits":[{"target":{"kind":"dataSource"},"op":"create","patch":{"name":"long default","type":"dataset","columns":$Columns,"rows":[[1]]}}]}""")
    }

    "succeed for a pipeline create whose inline dataset root has a long default" in {
      appliedThenUndone(
        s"""{"edits":[{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"long default pipeline","roots":[
           |{"type":"dataset","name":"long default root","staticConfig":{"columns":$Columns,"rows":[[1]]}}],"steps":[],"outputs":[]}}]}""".stripMargin)
    }
  }
}
