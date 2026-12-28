package com.helio.services.pipelines

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.File
import scala.io.Source

/** HEL-2272 guard: production code writes saved rows only through `NodeSnapshotRepository.replaceForOutputs`, which checks
 *  under the pipeline-row lock that an Output is still on the node. The plain `overwriteRows` family writes unconditionally
 *  and stays for specs; a production caller of it could bring back rows a delete removed. */
class NodeSnapshotWriterGuardSpec extends AnyWordSpec with Matchers {

  private val base = new File(if (new File("src/main/scala/com/helio").isDirectory) "src/main/scala/com/helio" else "backend/src/main/scala/com/helio")

  private val Declaring = Set("NodeSnapshotRepository.scala", "NodeSnapshotOverwriteOps.scala")
  private val Writers   = Seq("RunSucceededWritesChain.scala", "PipelineRunBackfill.scala")

  private def sources(dir: File): Vector[File] =
    dir.listFiles().toVector.flatMap(f => if (f.isDirectory) sources(f) else Vector(f).filter(_.getName.endsWith(".scala")))

  private def text(file: File): String = {
    val src = Source.fromFile(file, "UTF-8")
    try src.mkString finally src.close()
  }

  /** A call on the snapshot repository: `binaryRefRepo.overwriteForNode` and doc references are not calls. */
  private val UncheckedCall = """[sS]napshot(Repo|s)\.overwriteRows(With|Action|ActionRendering)?\(""".r

  "the production writers of saved rows" should {
    "be the only callers of the checked write, and call no unchecked one" in {
      val all = sources(base)
      all.size should be > 100
      val unchecked = all.filterNot(f => Declaring(f.getName)).filter(f => UncheckedCall.findFirstIn(text(f)).isDefined).map(_.getName)
      unchecked shouldBe empty
      val checked = all.filter(f => text(f).contains("nodeSnapshotRepo.replaceForOutputs(")).map(_.getName)
      checked.sorted shouldBe Writers.sorted
    }
  }
}
