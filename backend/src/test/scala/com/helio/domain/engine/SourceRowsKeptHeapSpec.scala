package com.helio.domain.engine

import com.helio.domain.engine.PipelineRowJson.Row
import com.helio.domain.engine.SourceRowsShapes._
import com.helio.domain.model.{CsvSource, CsvSourceConfig, DataSourceId, UserId}
import com.helio.infrastructure.storage.LocalFileSystem
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.time.Instant
import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration._

/** HEL-1987 task 1.2: the heap a source read KEEPS (the rows the run walk is later handed), per kind and shape, through the engine's own conversion.
 *  Gated by `HELIO_ROWS_HEAP_EVIDENCE_PATH` (report file, appended); `HELIO_ROWS_HEAP_PART` selects `rest`, `csv`, `dataset` (default all).
 *  Per shape: `js` = the JSON rows alone, `full` = JSON rows + engine rows live (the in-read peak after extraction), `kept` = engine rows alone
 *  (what a run holds after the read), all after a double GC, MB = 1,048,576, minus a double-GC baseline taken before anything was built.
 *  Method as `DefaultReadHeapSpec` / `SqlReadMeasure`. Measurement only: no production behaviour. */
class SourceRowsKeptHeapSpec extends AnyWordSpec with Matchers {

  private val evidencePath = sys.env.get("HELIO_ROWS_HEAP_EVIDENCE_PATH")
  private val part         = sys.env.getOrElse("HELIO_ROWS_HEAP_PART", "rest,csv,dataset").split(",").toSet

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  private def mb(bytes: Long): Double = bytes / Mb

  /** Builds, converts and samples in its own frame so the JSON rows are unreachable once it returns (an interpreted caller frame would keep them live). */
  private def buildRest(s: RestShape, base: Long): (Seq[Row], Double, Double, Feat) = {
    val js     = restRead(s)
    val jsMb   = mb(usedAfterGc() - base)
    val f      = featOf(js)
    val engine = toEngineRows(js)
    val fullMb = mb(usedAfterGc() - base)
    require(engine.size == js.size)
    (engine, jsMb, fullMb, f)
  }

  private def measureRest(s: RestShape): Unit = {
    val base = usedAfterGc()
    val (engine, jsMb, fullMb, f) = buildRest(s, base)
    val n      = engine.size
    val keptMb = mb({ val u = usedAfterGc(); require(engine.nonEmpty); u } - base)
    append(f"REST ${s.name}%-40s rows $n%6d pageRows ${s.pageRows}%6d js $jsMb%7.1f full $fullMb%7.1f kept $keptMb%7.1f MB perRowFull ${fullMb * Mb / n}%8.0f perRowKept ${keptMb * Mb / n}%8.0f feat values ${f.values}%d keys ${f.keys}%d chars ${f.chars}%d keyChars ${f.keyChars}%d")
  }

  private val restShapes = Vector(
    RestShape("SL sleeper 1300B default-cap", 1000, 1000, sleeperRow(_, 1300)),
    RestShape("SL sleeper 1300B single page 12900", 12900, 12900, sleeperRow(_, 1300)),
    RestShape("SL sleeper 1300B paged 25000 (4 pages)", 25000, 6500, sleeperRow(_, 1300)),
    RestShape("S2 flat 660B default-cap", 1000, 1000, flatRow(_, 660)),
    RestShape("S2 flat 660B opt-in 25000 single", 25000, 25000, flatRow(_, 660)),
    RestShape("R2 nested orders default-cap", 1000, 1000, order),
    RestShape("R2 nested orders paged 25000", 25000, 8000, order),
    RestShape("R3 40-field wide 25000 single", 25000, 25000, wideRow),
    RestShape("R4 time-series pairs 25000 single", 25000, 25000, pair),
    RestShape("R5 long text 4KB 1000", 1000, 1000, longText),
    RestShape("R5 long text 4KB opt-in 4000", 4000, 4000, longText),
    RestShape("S5d 4-field objects 25000 single", 25000, 25000, fourField)
  )

  private val csvEngine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")))

  private def csvSource: CsvSource =
    CsvSource(DataSourceId("csv-measure"), "csv", UserId("u"), Instant.EPOCH, Instant.EPOCH, CsvSourceConfig("x.csv"))

  private def parseCsv(rows: Int, cols: Int, cellChars: Int, base: Long): (Seq[Row], Int, Double, Double) = {
    val bytes   = csvBytes(rows, cols, cellChars)
    val bytesMb = mb(usedAfterGc() - base)
    val parsed  = Await.result(csvEngine.csvRowsWithinLimits(csvSource, bytes), 2.minutes)._1
    val withBytes = mb(usedAfterGc() - base)
    require(bytes.nonEmpty)
    (parsed, bytes.length, bytesMb, withBytes)
  }

  private def measureCsv(name: String, rows: Int, cols: Int, cellChars: Int): Unit = {
    val base = usedAfterGc()
    val (parsed, nBytes, bytesMb, withBytes) = parseCsv(rows, cols, cellChars, base)
    val keptMb = mb({ val u = usedAfterGc(); require(parsed.nonEmpty); u } - base)
    append(f"CSV $name%-34s rows ${parsed.size}%6d cols $cols%4d bytes $nBytes%9d (${nBytes / Mb}%5.1f MiB) rawBytesLive $bytesMb%6.1f bytes+rows $withBytes%7.1f kept $keptMb%7.1f MB keptPerByte ${keptMb * Mb / nBytes}%5.2f peakPerByte ${withBytes * Mb / nBytes}%5.2f")
  }

  private def parseDataset(rows: Int, cols: Int, textChars: Int, base: Long): (Seq[Row], Double, Double, Feat) = {
    val obj   = datasetObject(rows, cols, textChars)
    val rawMb = mb(usedAfterGc() - base)
    val f     = feat(obj.fields("rows"))
    val parsed = PipelineRowJson.parseStaticRows(obj)
    val both  = mb(usedAfterGc() - base)
    require(obj.fields.nonEmpty)
    (parsed, rawMb, both, f)
  }

  private def measureDataset(name: String, rows: Int, cols: Int, textChars: Int): Unit = {
    val base = usedAfterGc()
    val (parsed, rawMb, both, f) = parseDataset(rows, cols, textChars, base)
    val keptMb = mb({ val u = usedAfterGc(); require(parsed.nonEmpty); u } - base)
    append(f"DATASET $name%-24s rows ${parsed.size}%5d cols $cols%4d rawJs $rawMb%7.2f raw+rows $both%7.2f kept $keptMb%7.2f MB perRowFull ${both * Mb / rows}%8.0f feat values ${f.values}%d chars ${f.chars}%d")
  }

  "The kept-rows measurement" should {
    "record REST kept rows (gated by HELIO_ROWS_HEAP_EVIDENCE_PATH)" in {
      assume(evidencePath.isDefined && part.contains("rest"), "not selected")
      append(s"== REST kept rows ${Instant.now()} (MB = 1,048,576; full = JSON rows + engine rows, kept = engine rows)")
      restShapes.foreach(measureRest)
    }
    "record CSV kept rows" in {
      assume(evidencePath.isDefined && part.contains("csv"), "not selected")
      append(s"== CSV kept rows ${Instant.now()}")
      measureCsv("C1 50000 x 6 short", 50000, 6, 8)
      measureCsv("C2 15000 x 20 x 50ch (byte cap)", 15000, 20, 50)
      measureCsv("C3 1000 x 300 x 50ch (cell cap)", 1000, 300, 50)
      measureCsv("C4 50000 x 1 x 300ch (row cap)", 50000, 1, 300)
      measureCsv("C5 2 MiB realistic 20000 x 8 x 12ch", 20000, 8, 12)
    }
    "record dataset kept rows" in {
      assume(evidencePath.isDefined && part.contains("dataset"), "not selected")
      append(s"== Dataset kept rows ${Instant.now()} (row cap 500)")
      measureDataset("D1 500 x 20 short", 500, 20, 12)
      measureDataset("D2 500 x 200 cols", 500, 200, 12)
      measureDataset("D3 500 x 10 x 2KB text", 500, 10, 2000)
    }
  }
}
