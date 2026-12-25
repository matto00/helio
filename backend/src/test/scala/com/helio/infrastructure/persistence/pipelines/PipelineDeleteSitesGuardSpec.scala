package com.helio.infrastructure.persistence.pipelines

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.File
import scala.io.Source
import scala.util.matching.Regex

/** HEL-2265 guard: main sources delete from `pipelines` only in [[PipelineDeletion]], which removes the saved rows that
 *  nothing cascades. It reads source text: raw SQL, and a Slick `.delete` on a chain that starts at a pipeline table
 *  query, directly or through a `val` of the same file. A query handed from one file to another escapes it. */
class PipelineDeleteSitesGuardSpec extends AnyWordSpec with Matchers {

  private val Helper = "PipelineDeletion.scala"

  private val root = new File(if (new File("src/main/scala/com/helio").isDirectory) "src/main/scala" else "backend/src/main/scala")

  private def scalaFiles(dir: File): Seq[File] =
    dir.listFiles().toSeq.flatMap(f => if (f.isDirectory) scalaFiles(f) else Seq(f).filter(_.getName.endsWith(".scala")))

  private def read(file: File): String = {
    val src = Source.fromFile(file, "UTF-8")
    try src.mkString finally src.close()
  }

  private val StringOrComment = "(\"\"\"[\\s\\S]*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\")|/\\*[\\s\\S]*?\\*/|//[^\\n]*".r
  private val RawDelete       = """(?i)\bdelete\s+from\s+(?:only\s+)?(?:"?public"?\s*\.\s*)?"?pipelines"?(?![\w])""".r
  private val TableQueryExpr  = """TableQuery\[(?:\w+\.)*PipelineTable\]"""
  private val HandleDecl      = ("""\b(\w+)\s*=\s*""" + TableQueryExpr).r

  private def withoutComments(text: String): String =
    StringOrComment.replaceAllIn(text, m => Regex.quoteReplacement(Option(m.group(1)).getOrElse(" ")))

  /** String contents blanked, so a bracket inside a literal cannot unbalance the chain walk. */
  private def withoutStrings(code: String): String = StringOrComment.replaceAllIn(code, _ => "\"\"")

  private def declaredHandles(code: String): Set[String] = HandleDecl.findAllMatchIn(code).map(_.group(1)).toSet

  private def skipSpace(code: String, from: Int): Int = {
    var i = from
    while (i < code.length && code.charAt(i).isWhitespace) i += 1
    i
  }

  private def skipBracketed(code: String, from: Int): Int = {
    var i     = from
    var depth = 0
    do {
      if ("([{".indexOf(code.charAt(i)) >= 0) depth += 1
      else if (")]}".indexOf(code.charAt(i)) >= 0) depth -= 1
      i += 1
    } while (depth > 0 && i < code.length)
    i
  }

  /** Whether the method chain continuing at `from` calls `.delete` with no argument list (Slick's delete action). */
  private def chainDeletes(code: String, from: Int): Boolean = {
    var i = skipSpace(code, from)
    while (i < code.length && code.charAt(i) == '.') {
      val start = skipSpace(code, i + 1)
      var end   = start
      while (end < code.length && (code.charAt(end).isLetterOrDigit || code.charAt(end) == '_')) end += 1
      i = skipSpace(code, end)
      val applied = i < code.length && "([{".indexOf(code.charAt(i)) >= 0
      if (code.substring(start, end) == "delete" && !applied) return true
      while (i < code.length && "([{".indexOf(code.charAt(i)) >= 0) i = skipSpace(code, skipBracketed(code, i))
    }
    false
  }

  /** What `text` deletes from `pipelines`; `handles` are the pipeline table query names declared anywhere. */
  private def hits(text: String, handles: Set[String]): Seq[String] = {
    val code  = withoutComments(text)
    val raw   = RawDelete.findAllIn(code).toSeq
    val chain = withoutStrings(code)
    def names(known: Set[String]) = (known.map(n => s"(?<![\\w.])$n(?!\\w)") + TableQueryExpr).mkString("(?:", "|", ")")
    var known = handles ++ declaredHandles(chain) + "pipelinesTable"
    var grew  = true
    while (grew) {
      val derived = ("""\bval\s+(\w+)\s*(?::[^=\n]+)?=\s*""" + names(known)).r.findAllMatchIn(chain).map(_.group(1)).toSet
      grew = !derived.subsetOf(known)
      known ++= derived
    }
    val slick = names(known).r.findAllMatchIn(chain).filter(m => chainDeletes(chain, m.end)).map(m => s"${m.matched}...delete").toSeq
    raw ++ slick
  }

  "the pipeline delete sites in main sources" should {
    "be the shared helper alone" in {
      val files   = scalaFiles(root).map(f => f -> read(f))
      val handles = files.flatMap { case (_, text) => declaredHandles(text) }.toSet
      handles should contain allOf ("pipelinesTable", "pipelines")
      val found = files.map { case (f, text) => f.getName -> hits(text, handles) }.filter(_._2.nonEmpty).toMap
      (found - Helper) shouldBe empty
      // The positive control: the scanner does see the helper's own delete.
      found.keySet should contain(Helper)
    }
  }

  "the scanner" should {
    val handles = Set("pipelinesTable", "pipelines")
    Seq(
      "a delete through a val"           -> "val owned = pipelinesTable.filter(r => r.id === id && r.ownerId === o)\n  x andThen owned.delete",
      "a delete on a filtered query"     -> "val d = pipelinesTable.filter(_.id.inSet(ids.map(f(_)))).delete",
      "a delete on a differently named handle" -> "pipelines\n    .filter(_.id === id)\n    .delete",
      "a delete on an inline table query" -> "TableQuery[PipelineRepository.PipelineTable].filter(_.id === id).delete",
      "a delete through two vals"        -> "val a = pipelinesTable.filter(_.tag === t)\nval b = a.filter(_.name === \")\")\nb.delete",
      "raw SQL"                          -> "sqlu\"DELETE FROM pipelines WHERE id = $id\"",
      "raw SQL, other case and schema"   -> "sqlu\"\"\"delete   from\n  public.pipelines where true\"\"\""
    ).foreach { case (label, source) =>
      s"hit $label" in {
        hits(source, handles) should have size 1
      }
    }

    "ignore other tables, a repository delete and a comment" in {
      val source =
        """// DELETE FROM pipelines
          |sqlu"DELETE FROM pipeline_roots WHERE pipeline_id = $id"
          |sqlu"DELETE FROM pipelines_archive"
          |val rows = stepsTable.filter(_.pipelineId === id).delete
          |pipelines.delete(id, user)""".stripMargin
      hits(source, handles) shouldBe empty
    }
  }
}
