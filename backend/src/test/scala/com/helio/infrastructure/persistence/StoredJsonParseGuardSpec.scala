package com.helio.infrastructure.persistence

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.File
import scala.io.Source
import scala.util.matching.Regex

/** HEL-2270 guard: nothing under `infrastructure/persistence` parses JSON with spray directly. Stored text is parsed by
 *  `StoredJson.parse`, which reads a raw U+FFFF and a long number; a copy of a stored value made after a plain parse would be the
 *  next row nothing can read. It reads source text, comments and string contents apart. */
class StoredJsonParseGuardSpec extends AnyWordSpec with Matchers {

  private val root = new File(
    if (new File("src/main/scala/com/helio").isDirectory) "src/main/scala/com/helio/infrastructure/persistence"
    else "backend/src/main/scala/com/helio/infrastructure/persistence"
  )

  private def scalaFiles(dir: File): Seq[File] =
    dir.listFiles().toSeq.flatMap(f => if (f.isDirectory) scalaFiles(f) else Seq(f).filter(_.getName.endsWith(".scala")))

  private def read(file: File): String = {
    val src = Source.fromFile(file, "UTF-8")
    try src.mkString finally src.close()
  }

  private val StringOrComment: Regex = "\"\"\"[\\s\\S]*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"|/\\*[\\s\\S]*?\\*/|//[^\\n]*".r
  private val PlainParse: Regex      = """\b(parseJson|JsonParser)\b""".r

  private def plainParses(text: String): Seq[String] = PlainParse.findAllIn(StringOrComment.replaceAllIn(text, " ")).toSeq

  "the detector" should {
    "find a plain parse in code and pass over one named in a comment or a string" in {
      plainParses("val a = row.data.parseJson") shouldBe Seq("parseJson")
      plainParses("val a = JsonParser(raw)") shouldBe Seq("JsonParser")
      plainParses("// parseJson\n/* JsonParser(x) */\nval s = \"parseJson\"\nStoredJson.parse(raw)") shouldBe empty
    }
  }

  "stored JSON under infrastructure/persistence" should {
    "be parsed only through StoredJson" in {
      val files = scalaFiles(root)
      info(s"scanned ${files.size} files under ${root.getPath}")
      files.size should be >= 100
      val found = files.flatMap(f => plainParses(read(f)).map(hit => s"${f.getName}: $hit"))
      found shouldBe empty
    }
  }
}
