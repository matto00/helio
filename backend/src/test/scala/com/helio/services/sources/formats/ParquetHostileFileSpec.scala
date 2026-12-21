package com.helio.services.sources.formats

import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import com.helio.services.sources.formats.ParquetChildProcess._
import com.helio.testkit.TempDirectorySupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}
import scala.jdk.CollectionConverters._

/** HEL-578 D10: files that must each exhaust the CHILD, in a different way. Each case asserts the child's own cause
 *  (the exit code of the process that decoded it), then the curated message, then that the server still parses a good file.
 *  "Some Left" would also pass when the child never started, so it is never the assertion. */
class ParquetHostileFileSpec extends AnyWordSpec with Matchers with TempDirectorySupport {

  import ParquetTestSupport.fixture

  // the launcher's temp dirs go to a root of this spec's own, so "no temp dir left" is never failed by another test JVM's child
  private val root = newTempDir("hel578-root-")
  private val settings = ParquetTestSupport.settings.copy(tempRoot = Some(root))

  private val caps = Caps.Default

  private def childRun(name: String): Outcome =
    launch(fixture(name), ParquetRows.childArgs(caps), caps.maxChildOutputBytes, settings)

  private def parse(name: String): Either[String, Vector[JsValue]] =
    ObjectFormatParser.parse(fixture(name), ObjectFormat.Parquet, caps, settings)

  private def stillServes(): Unit = ObjectFormatParser.parse(fixture("types_snappy.parquet"), ObjectFormat.Parquet, caps, settings).map(_.size) shouldBe Right(3)

  private def exitCode(o: Outcome): Int = { o shouldBe a[Exited]; o.asInstanceOf[Exited].code }

  "a hostile Parquet file" should {

    "that asks for 400 MiB of heap in one value ends the child out of memory, and is the limits error" in {
      exitCode(childRun("hostile_heap_string.parquet")) shouldBe ParquetChildMain.ExitOutOfMemory
      parse("hostile_heap_string.parquet") shouldBe Left(ObjectFormatLimits.message(ObjectFormat.Parquet, caps))
      stillServes()
    }

    "that exhausts only direct memory (a 70 MiB snappy page) ends the child out of memory, from the caught error" in {
      exitCode(childRun("hostile_direct_snappy.parquet")) shouldBe ParquetChildMain.ExitOutOfMemory
      parse("hostile_direct_snappy.parquet") shouldBe Left(ObjectFormatLimits.message(ObjectFormat.Parquet, caps))
      stillServes()
    }

    "that exhausts direct memory with the heap raised to 1 GiB, so only the direct limit can end it, still exits out of memory" in {
      // at -Xmx256m the heap runs out too (also exit 3), which would hide a missing -XX:MaxDirectMemorySize; with a 1 GiB heap the
      // 70 MiB page decodes unless the 64 MiB direct limit refuses it, and the output then passes the output cap instead
      val roomy = settings.copy(extraJvmFlags = Seq("-Xmx1g"))
      exitCode(launch(fixture("hostile_direct_snappy.parquet"), ParquetRows.childArgs(caps), caps.maxChildOutputBytes, roomy)) shouldBe ParquetChildMain.ExitOutOfMemory
    }

    "whose footer claims 1.5 billion schema elements ends the child out of memory inside the footer read" in {
      exitCode(childRun("hostile_forged_list_count.parquet")) shouldBe ParquetChildMain.ExitOutOfMemory
      parse("hostile_forged_list_count.parquet") shouldBe Left(ObjectFormatLimits.message(ObjectFormat.Parquet, caps))
      stillServes()
    }

    "whose schema nests 20,000 groups overflows the child's stack, which is 'not a valid Parquet file'" in {
      exitCode(childRun("hostile_deep_schema.parquet")) shouldBe ParquetChildMain.ExitInvalid
      parse("hostile_deep_schema.parquet").left.toOption.get should include("not a valid Parquet file")
      stillServes()
    }

    "leaves no process, no crash file and no temp dir behind" in {
      val cwd = Files.list(Paths.get(".")).iterator().asScala.map(_.getFileName.toString).toSet
      for (f <- Seq("hostile_heap_string.parquet", "hostile_direct_snappy.parquet", "hostile_forged_list_count.parquet", "hostile_deep_schema.parquet")) parse(f)
      Thread.sleep(200)
      ProcessHandle.current().children().count() shouldBe 0L
      Files.list(Paths.get(".")).iterator().asScala.map(_.getFileName.toString).toSet shouldBe cwd
      ParquetTestSupport.entriesOf(root) shouldBe empty
    }
  }

  "the child's footer checks" should {
    def args(rows: Long, cells: Long, values: Long) = Seq(rows, cells, values).map(_.toString)
    def code(name: String, a: Seq[String]) = exitCode(launch(fixture(name), a, caps.maxChildOutputBytes, settings))

    "end with the cap exit code when the footer's row count passes the row cap (a)" in {
      code("rows2000.parquet", args(1999, 1000000, 1000000)) shouldBe ParquetChildMain.ExitCap
      code("rows2000.parquet", args(2000, 1000000, 1000000)) shouldBe 0
    }
    "end with the cap exit code when rows x columns passes the cell cap (b)" in {
      code("types_none.parquet", args(1000, 44, 1000000)) shouldBe ParquetChildMain.ExitCap
      code("types_none.parquet", args(1000, 45, 1000000)) shouldBe 0
    }
    "end with the cap exit code when the footer's leaf value count passes the value budget (c)" in {
      code("types_none.parquet", args(1000, 1000000, 10)) shouldBe ParquetChildMain.ExitCap
      code("types_none.parquet", args(1000, 1000000, 1000000)) shouldBe 0
    }
    "end with the unsupported exit code for a brotli file" in {
      code("types_brotli.parquet", args(1000, 1000000, 1000000)) shouldBe ParquetChildMain.ExitUnsupported
    }
    "end with the invalid exit code for a truncated file" in {
      code("truncated.parquet", args(1000, 1000000, 1000000)) shouldBe ParquetChildMain.ExitInvalid
    }
  }
}
