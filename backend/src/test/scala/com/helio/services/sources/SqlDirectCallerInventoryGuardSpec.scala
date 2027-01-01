package com.helio.services.sources

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.File
import scala.io.Source

/** GUARD (a source-text scan, not a proof; the route specs carry the proof): HEL-2000's inventory of the SQL driver's direct callers (design D1) stays
 *  complete. A NEW call of `SqlConnectorDriver.(inferSchema|inferSchemaPooled|execute|executePooled|fetch|fetchPooled)`, or `SqlConnectorDriver` passed as
 *  the driver of `CreateSourceEnvelope.build` / `ConnectionTest.run`, anywhere in `backend/src/main/scala` outside the driver itself, fails this spec until
 *  its author adds it to [[expected]] AND gives it a claim (or states its residual in design D1). Comments are stripped before matching (several comments
 *  name these methods), and the comparison is PER (file, entry) COUNT, not a set, so a second call added in an already-listed file is caught too.
 *  Failable: the cases below feed the scanner a synthetic added call in a listed file and in a new file. */
class SqlDirectCallerInventoryGuardSpec extends AnyWordSpec with Matchers {

  /** (file name, entry) -> number of calls. Rows of design D1: 1 refresh and 2 preview (`SourceRefreshPreviewOps`), 3 infer and 8 connection test
   *  (`SourceInferTestOps`), 4 analyze (`PipelineProposalAnalyze`), 5 and 6 create / config edit (both through `CreateSourceEnvelope.buildSql`), 7 the inline
   *  dry run (`SourceService`), and the engine's own loader unit (`EngineSourceLoadOps`). */
  private val expected: Map[(String, String), Int] = Map(
    ("SourceRefreshPreviewOps.scala", "inferSchemaPooled")                -> 1,
    ("SourceRefreshPreviewOps.scala", "executePooled")                    -> 1,
    ("SourceInferTestOps.scala", "inferSchema")                           -> 1,
    ("SourceInferTestOps.scala", "ConnectionTest.run(SqlConnectorDriver") -> 1,
    ("PipelineProposalAnalyze.scala", "inferSchema")                      -> 1,
    ("CreateSourceEnvelope.scala", "inferSchema")                         -> 1,
    // HEL-2279: the 100-row sample of an incremental source's create and edit, under the request's rows claim (`buildSqlIncremental`).
    ("CreateSourceEnvelope.scala", "execute")                             -> 1,
    ("SourceService.scala", "inferSchema")                               -> 1,
    ("EngineSourceLoadOps.scala", "fetchPooled")                          -> 1
  )

  private val Call   = """SqlConnectorDriver\.(inferSchemaPooled|inferSchema|executePooled|execute|fetchPooled|fetch)\b""".r
  private val AsArg  = """(CreateSourceEnvelope\.build|ConnectionTest\.run)\(\s*SqlConnectorDriver\b""".r
  private val Block  = """(?s)/\*.*?\*/""".r
  private val Line   = """//[^\n]*""".r

  private def stripComments(text: String): String = Line.replaceAllIn(Block.replaceAllIn(text, ""), "")

  /** The scanner: files (name, text) -> per (file, entry) call counts, the driver's own file excluded. */
  private def scan(files: Seq[(String, String)]): Map[(String, String), Int] =
    files.filterNot(_._1 == "SqlConnectorDriver.scala").flatMap { case (name, text) =>
      val code  = stripComments(text)
      val calls = Call.findAllMatchIn(code).map(m => (name, m.group(1))).toSeq
      val args  = AsArg.findAllMatchIn(code).map(m => (name, s"${m.group(1)}(SqlConnectorDriver")).toSeq
      calls ++ args
    }.groupBy(identity).view.mapValues(_.size).toMap

  private def repoRoot(): File = {
    def search(dir: File, depth: Int): File =
      if (new File(dir, "backend/src/main/scala").isDirectory) dir
      else if (depth <= 0 || dir.getParentFile == null) fail("could not locate backend/src/main/scala")
      else search(dir.getParentFile, depth - 1)
    search(new File(".").getCanonicalFile, 5)
  }

  private def scalaFiles(dir: File): Vector[File] =
    Option(dir.listFiles()).map(_.toVector).getOrElse(Vector.empty).flatMap { f =>
      if (f.isDirectory) scalaFiles(f) else if (f.getName.endsWith(".scala")) Vector(f) else Vector.empty
    }

  private def mainTree(): Seq[(String, String)] =
    scalaFiles(new File(repoRoot(), "backend/src/main/scala")).map { f =>
      val src = Source.fromFile(f, "UTF-8")
      try (f.getName, src.mkString) finally src.close()
    }

  "GUARD: the SQL driver's direct callers in backend/src/main/scala" should {
    "be exactly the inventory, per file and entry, with comments ignored" in {
      scan(mainTree()) shouldBe expected
    }

    "go red when ONE call is added in an already-listed file" in {
      val added = mainTree().map {
        case ("SourceService.scala", text) => ("SourceService.scala", text + "\nval x = SqlConnectorDriver.inferSchema(c, ctx)\n")
        case other                         => other
      }
      scan(added) should not be expected
    }

    "go red when ONE call is added in a new file" in {
      scan(mainTree() :+ (("NewCaller.scala", "object N { SqlConnectorDriver.execute(c, 1) }"))) should not be expected
    }

    "ignore a call named only in a comment" in {
      scan(mainTree() :+ (("Doc.scala", "// SqlConnectorDriver.execute(c)\n/* SqlConnectorDriver.fetchPooled(s) */"))) shouldBe expected
    }
  }
}
